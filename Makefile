SDK_ROOT ?= $(HOME)/Android/Sdk
EMULATOR ?= $(SDK_ROOT)/emulator/emulator
ADB_BIN ?= $(SDK_ROOT)/platform-tools/adb
# Photo frame (Android 6.0.1 / API 23) reachable over adb TCP.
FRAME_IP ?= 192.168.1.10
FRAME := $(FRAME_IP):5555
# Set SERIAL to target a specific device, e.g. `make run SERIAL=emulator-5554`.
SERIAL ?=
ADB = $(ADB_BIN) $(if $(SERIAL),-s $(SERIAL))
AVD ?= Test
GRADLEW ?= ./gradlew

APP_ID := se.sonosdisplay
MAIN_ACTIVITY := $(APP_ID)/.MainActivity
APK := app/build/outputs/apk/debug/app-debug.apk
RELEASE_APK := app/build/outputs/apk/release/app-release.apk
COVERS ?= covers
FRAME_COVERS := /sdcard/Pictures/SonosDisplay
# The frame's stock photo app (its home screen) and its firmware updater.
STOCK_APPS := com.waophoto.smartframe com.waophoto.fota

.DEFAULT_GOAL := help

.PHONY: help studio test check build release frame-release clean kvm-check avds emulator emulator-cold emulator-headless emulator-stop wait sideload sideload-only launch run devices logcat uninstall frame-connect frame-disconnect frame-run frame-home frame-restore push-covers screenshot

help: ## Show available targets
	@echo "Sonos Display Makefile (AVD=$(AVD), SDK_ROOT=$(SDK_ROOT))"
	@echo ""
	@grep -E '^[a-zA-Z0-9_-]+:.*?## ' $(MAKEFILE_LIST) | awk 'BEGIN {FS = ":.*?## "}; {printf "  \033[36m%-18s\033[0m %s\n", $$1, $$2}'

studio: ## Open this project in Android Studio
	nohup android-studio "$(CURDIR)" >/dev/null 2>&1 &

test: ## Run the unit tests
	$(GRADLEW) testDebugUnitTest

check: test ## Run the unit tests and lint, as GitHub does before building
	$(GRADLEW) lintDebug

build: ## Build the debug APK
	$(GRADLEW) assembleDebug

release: test ## Test, then build the release APK (signed when SIGNING_* is set)
	$(GRADLEW) assembleRelease

clean: ## Clean Gradle build outputs
	$(GRADLEW) clean

kvm-check: ## Check KVM hardware acceleration for the emulator
	ls -la /dev/kvm
	$(EMULATOR) -avd $(AVD) -accel-check

avds: ## List available Android Virtual Devices
	$(EMULATOR) -list-avds

emulator: ## Start the emulator in the background with KVM
	nohup $(EMULATOR) -avd $(AVD) >/tmp/emulator-$(AVD).log 2>&1 &
	@echo "Started AVD '$(AVD)' (log: /tmp/emulator-$(AVD).log). Run 'make wait' to wait for boot."

emulator-cold: ## Cold-boot the emulator in the background (ignore snapshot)
	nohup $(EMULATOR) -avd $(AVD) -no-snapshot-load >/tmp/emulator-$(AVD).log 2>&1 &
	@echo "Cold-booting AVD '$(AVD)' (log: /tmp/emulator-$(AVD).log). Run 'make wait' to wait for boot."

emulator-headless: ## Start the emulator headless (no GUI window or audio)
	nohup $(EMULATOR) -avd $(AVD) -no-window -no-audio >/tmp/emulator-$(AVD).log 2>&1 &
	@echo "Started headless AVD '$(AVD)' (log: /tmp/emulator-$(AVD).log). Run 'make wait' to wait for boot."

emulator-stop: ## Gracefully stop the running emulator
	$(ADB) emu kill

wait: ## Wait until the emulator finishes booting
	$(ADB) wait-for-device
	@until [ "$$($(ADB) shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ]; do \
		sleep 2; \
	done
	@echo "Emulator booted and ready."

sideload: test build ## Test, build the debug APK and sideload it via adb install -r
	$(ADB) install -r -g $(APK)
	$(ADB) shell appops set $(APP_ID) SYSTEM_ALERT_WINDOW allow

sideload-only: ## Sideload existing debug APK via adb without rebuilding
	$(ADB) install -r -g $(APK)
	$(ADB) shell appops set $(APP_ID) SYSTEM_ALERT_WINDOW allow

launch: ## Launch MainActivity on the connected emulator/device
	$(ADB) shell am start -n $(MAIN_ACTIVITY)

run: sideload launch ## Build, sideload, and launch the app on the emulator

devices: ## List connected adb devices and emulators
	$(ADB) devices

# `logcat --pid` and a working `pidof` need Android 7+, so find the PID
# via `ps` and filter on it to also support the API 23 frame.
logcat: ## Stream logcat filtered to the app's PID
	@pid="$$($(ADB) shell ps | tr -d '\r' | awk '$$NF == "$(APP_ID)" { print $$2 }')"; \
	if [ -z "$$pid" ]; then echo "$(APP_ID) is not running"; exit 1; fi; \
	$(ADB) logcat -v threadtime | grep --line-buffered -E "^\S+ \S+ +$$pid "

frame-connect: ## Connect adb to the photo frame over Wi-Fi (FRAME_IP)
	$(ADB_BIN) connect $(FRAME)

frame-disconnect: ## Disconnect adb from the photo frame
	$(ADB_BIN) disconnect $(FRAME)

frame-run: frame-connect ## Test, build, install and launch the app on the photo frame
	$(MAKE) run SERIAL=$(FRAME)

frame-release: release frame-connect ## Test, build and install the release APK on the photo frame
	$(ADB_BIN) -s $(FRAME) install -r $(RELEASE_APK)
	$(ADB_BIN) -s $(FRAME) shell am start -n $(MAIN_ACTIVITY)

frame-home: ## Make Sonos Display the frame's home screen (disables the stock apps)
	$(ADB) shell am start -n $(MAIN_ACTIVITY)
	for p in $(STOCK_APPS); do $(ADB) shell pm disable $$p; done
	$(ADB) shell am start -a android.intent.action.MAIN -c android.intent.category.HOME

frame-restore: ## Re-enable the frame's stock photo app and updater
	for p in $(STOCK_APPS); do $(ADB) shell pm enable $$p; done

push-covers: ## Copy cover images from COVERS (default ./covers) to the frame
	$(ADB) shell mkdir -p $(FRAME_COVERS)
	$(ADB) push $(COVERS)/. $(FRAME_COVERS)/
	$(ADB) shell rm -f $(FRAME_COVERS)/manifest.json

screenshot: ## Save a screenshot of the device to screenshot.png
	$(ADB) exec-out screencap -p > screenshot.png

uninstall: ## Uninstall the app from the emulator/device
	$(ADB) uninstall $(APP_ID)
