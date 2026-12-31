---
name: lofit-release
description: Tag a Lofit release and push its commits and tag to GitHub after running the full Android test suite and writing a user-facing changelog. Use for Lofit release or version-tag requests.
---

# Lofit release

Before any other release step, run `git status --porcelain=v1 --untracked-files=normal --ignore-submodules=none` in the Lofit repository. If the check fails, stop and report the error. If it lists any staged, unstaged, or untracked changes, stop immediately and report them unless the user explicitly says to ignore uncommitted changes for this release. With that override, leave the changes untouched and test and release only the committed `HEAD`.

Read the repository's `AGENTS.md` and release workflow before continuing.

1. Find the highest existing `v0.major.minor` tag by version. Unless the user gives a version, increment its final number (for example, `v0.4.1` becomes `v0.4.2`). Check that the new tag does not exist. If no matching tag exists, ask for the version.
2. Review changes from that tag to `HEAD`, including commits and relevant diffs. Write a short changelog in terms of what users can do or notice. Include technical changes only when they have a major effect on user experience, such as performance. Do not invent changes.
3. Run `./scripts/scan-cves.sh` before unit tests. Report any `NEW` matches with their scope and advisory ID. Findings are advisory. If the scan itself fails, stop and report the error.
4. Run `./gradlew test lintRelease`. Run the full instrumented suite once using visible, isolated emulators. Default to `shards=1`. Set `shards=2` only when the user explicitly requests two emulators.

   Before starting or reusing test emulators, check the host process table for a running Steam game. Inspect the current user's live processes under `/proc` for a nonzero `SteamAppId`, `SteamGameId`, or `STEAM_COMPAT_APP_ID` in their environment. Steam client and web helper processes alone do not indicate a game. If the sandbox hides host processes, run the read-only check on the host. If a game is running or the host check is unavailable, set `shards=1` and use only shard 0. Stop any idle extra test AVDs belonging to this checkout before the one-shard run.

   Before launch, configure each selected AVD under `build/test-avds/`. For a missing shard, copy the installed template's profile and create the AVD descriptor using the naming and layout in `create_emulators()` in `scripts/test-sharded.py`. Set these values in each selected AVD's `config.ini`:

   ```ini
   hw.gpu.enabled=yes
   hw.gpu.mode=host
   fastboot.forceColdBoot=yes
   fastboot.forceFastBoot=no
   ```

   Set `hw.audioOutput=no` in each selected test AVD when the host check detects a running Steam game. Otherwise set `hw.audioOutput=yes` so a previous mute does not carry over.

   The stable setup on this host uses Mesa llvmpipe through the emulator's host OpenGL backend and Mesa Lavapipe for Vulkan. The runner reuses running shards by name. Before reusing a shard, check its startup log in `${TMPDIR:-/tmp}/lofit-emulator-<AVD name>.log` for a cold boot and llvmpipe on both the OpenGL adapter and the selected Vulkan device. Confirm the process has a visible window and check `hw.audioOutput` in the shard’s generated `hardware-qemu.ini` (`false` when muted, `true` otherwise). If the settings differ, restart only the affected isolated shard with the environment below. Renderer variables take effect at emulator startup.

   ```sh
   LOFIT_EMULATOR_HEADLESS=0 LIBGL_ALWAYS_SOFTWARE=true \
     VK_DRIVER_FILES=/usr/share/vulkan/icd.d/lvp_icd.x86_64.json \
     ./scripts/test-sharded.py --shards "$shards"
   ```

   This run covers instrumented testing for the release. Require a successful runner exit, complete test discovery and coverage collection. Report any skips. If tests, lint or shard validation fail, stop before tagging and report the failure.
5. Create an annotated tag at `HEAD`. Its message must start with the tag name on the first line, followed by a blank line and the changelog. Use the same changelog as the tag message. Verify the tag points to `HEAD` and the message is correct.
6. For a release request, push the tested branch and its verified tag to GitHub together unless the user requests a local-only release. With the release branch in `branch` and the verified tag name in `tag`, run `git push --atomic origin "refs/heads/$branch:refs/heads/$branch" "refs/tags/$tag:refs/tags/$tag"`. If Git rejects the push, report the rejection and leave the remote refs intact.

Skip GitHub Actions build status checks unless the user asks for them. Do not deploy a release build to a phone.

## Emulator cleanup

At the end of the release, including on failure or cancellation, shut down all isolated test emulators this release started or reused. Keep them running between retries. Once the test runner has stopped, match each `emulator-*` serial to this release's exact shard names under `build/test-avds/` using `adb -s "$serial" emu avd name`. Run `adb -s "$serial" emu kill` only for confirmed matches. Wait up to 30 seconds for them to disappear from `adb devices` and report any that remain. Leave unrelated devices and AVD data untouched.
