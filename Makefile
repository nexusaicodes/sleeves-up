# Every command this repo has. A bare verb covers all this machine can do, and a suffix one part of it.
# CI and the git hooks run the same scripts, so a pass here is a pass there. Written for the GNU Make 3.81
# that macOS ships.

GRADLE := scripts/gradle.sh
MAC := $(filter Darwin,$(shell uname -s))

# A bare verb leaves iOS out where there is no Mac, and says so.
ios = $(if $(MAC),$(1),skipped-$(1))

.DEFAULT_GOAL := help
.PHONY: help
help: ## List the commands
	@awk -F ':.*## ' '/^[a-z-]+:.*## / { printf "  \033[1m%-22s\033[0m %s\n", $$1, $$2 }' $(MAKEFILE_LIST)
	@echo
	@echo "  ARGS reaches the tool underneath: make test-shared ARGS='--tests \"*ConsistencyStatsTest\"'"

.PHONY: setup
setup: ## Turn on the git hooks, and say what this machine still needs
	scripts/setup.sh

# A check runs to its end and then fails, so one run reports every failure rather than the first. Gradle and
# make each have their own option for that.
.PHONY: check check-android check-ios check-scripts
check: ## Everything, as CI runs it
	@$(MAKE) --no-print-directory --keep-going check-scripts check-android $(if $(MAC),check-ios,lint-swift skipped-check-ios)
check-android: ## Kotlin lint, unit tests, Android lint and every guard that reads the sources
	$(GRADLE) check -x :shared:iosSimulatorArm64Test --continue --stacktrace $(ARGS)
check-ios: ## Swift lint, and the shared code's and the app's tests on a simulator
	@$(MAKE) --no-print-directory --keep-going lint-swift test-ios
check-scripts: ## The scripts, git hooks and workflows
	@$(MAKE) --no-print-directory --keep-going lint-scripts test-scripts

.PHONY: test test-android test-shared test-ios test-scripts
test: test-scripts test-android test-shared $(call ios,test-ios) ## Every unit test
test-android: ## The Android app's tests
	$(GRADLE) :app:testDebugUnitTest $(ARGS)
test-shared: ## The shared code's tests, on the JVM
	$(GRADLE) :shared:jvmTest $(ARGS)
test-ios: ## The shared code's tests and the iOS app's, on a simulator
	ios/test.sh $(ARGS)
test-scripts: ## The scripts and git hooks, each against a planted defect
	scripts/test.sh

.PHONY: lint lint-kotlin lint-scripts lint-swift
lint: lint-kotlin lint-scripts lint-swift ## Static analysis
lint-kotlin: ## ktlint and detekt
	$(GRADLE) staticAnalysis $(ARGS)
lint-scripts: ## shellcheck and actionlint
	scripts/lint.sh scripts
lint-swift: ## SwiftLint
	scripts/lint.sh swift

.PHONY: format format-kotlin format-swift
format: format-kotlin format-swift ## Fix what can be fixed automatically
format-kotlin: ## ktlint's fixes
	$(GRADLE) ktlintFormat $(ARGS)
format-swift: ## SwiftLint's fixes
	scripts/lint.sh swift --fix $(ARGS)

.PHONY: build build-android build-android-release build-ios build-ios-release install-android
build: build-android $(call ios,build-ios) ## A debug build of each app
build-android: ## The debug APK
	$(GRADLE) :app:assembleDebug $(ARGS)
build-android-release: ## The release APK, and the guard that reads it
	$(GRADLE) :app:assembleRelease :app:verifyPackagedFonts $(ARGS)
build-ios: ## The app for the simulator
	ios/build.sh simulator $(ARGS)
build-ios-release: ## The Release build for a device, unsigned
	ios/build.sh device $(ARGS)
install-android: ## The debug APK, onto a connected device
	$(GRADLE) :app:installDebug $(ARGS)

.PHONY: release-android release-ios
release-android: ## The signed .aab to upload to Play, from main
	scripts/release-check.sh android
	$(GRADLE) :app:bundleRelease
	@echo "Ready to upload: android/build/outputs/bundle/release/app-release.aab"
release-ios: ## The signed .ipa to upload to App Store Connect, from main: TEAM=<Apple team id>
	scripts/release-check.sh ios
	ios/release.sh "$(TEAM)"

.PHONY: outdated
outdated: ## List newer releases of every library, plugin, action and tool
	@scripts/outdated.py

skipped-%:
	@echo "$*: skipped, it needs a Mac"
