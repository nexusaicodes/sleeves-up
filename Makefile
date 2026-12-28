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
	@awk -F ':.*## ' '/^[a-z-]+:.*## / { printf "  \033[1m%-17s\033[0m %s\n", $$1, $$2 }' $(MAKEFILE_LIST)
	@echo
	@echo "  ARGS reaches the tool underneath: make test-shared ARGS='--tests \"*ConsistencyStatsTest\"'"

.PHONY: setup
setup: ## Turn on the git hooks, and say what this machine still needs
	scripts/setup.sh

##
.PHONY: check check-android check-ios check-scripts
check: check-scripts check-android $(call ios,check-ios) ## Everything, as CI runs it
check-android: ## Kotlin lint, unit tests, Android lint, every verify* guard and the release APK
	$(GRADLE) check -x :shared:iosSimulatorArm64Test $(ARGS)
check-ios: test-ios ## The shared code and the app, on a simulator
check-scripts: lint-scripts test-scripts ## The scripts, git hooks and workflows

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

.PHONY: lint lint-kotlin lint-scripts
lint: lint-kotlin lint-scripts ## Static analysis
lint-kotlin: ## ktlint and detekt
	$(GRADLE) staticAnalysis $(ARGS)
lint-scripts: ## shellcheck and actionlint
	scripts/lint.sh

.PHONY: format format-kotlin
format: format-kotlin ## Fix what can be fixed automatically
format-kotlin: ## ktlint's fixes
	$(GRADLE) ktlintFormat $(ARGS)

.PHONY: build build-android build-ios install-android
build: build-android $(call ios,build-ios) ## A debug build of each app
build-android: ## The debug APK
	$(GRADLE) :app:assembleDebug $(ARGS)
build-ios: ## The app for the simulator
	ios/build.sh simulator $(ARGS)
install-android: ## The debug APK, onto a connected device
	$(GRADLE) :app:installDebug $(ARGS)

.PHONY: outdated
outdated: ## List newer releases of every library, plugin, action and tool
	@scripts/outdated.py

skipped-%:
	@echo "$*: skipped, it needs a Mac"
