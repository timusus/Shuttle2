# Screenshot evidence for audits and issues

- **`support/scripts/design-shots.sh`**, one background call that leases emulator/simulator lanes and
  writes the whole set:
  `detach start design-shots -- support/scripts/design-shots.sh --platform both [--screens home,now-playing] [--devices …] [--matrix quick|full] [--contact-sheet]`,
  then `detach wait design-shots`.
- `--devices` picks form factors: Android `phone,tablet,foldable`, iOS `iphone,ipad`; default
  `phone,iphone` (tablet/foldable are `wm size` overrides, not AVDs). `--matrix` picks theme × text:
  `quick` = light + dark at default text, `full` adds font scale 2.0 / AX5. **Audits use `--matrix full`
  with the default devices** (4 cells per screen per platform). `--ios-source jellyfin` streams from the
  test server instead of importing the artwork `library` fixture locally; `--ios-profile default`
  targets iOS 18.5 instead of the iOS 26 simulator.
- Before the matrix each device plays a seeded listening history (four albums by four artists, two of
  them twice, then Blue Hours paused part-way) so Home shows Jump Back In with a resume card; the plays
  are all from today, so Heavy Rotation, Around This Time and Rediscover stay hidden. `--no-history`
  skips this and saves about 6 minutes per device.
- Output lands in `shots/<run>/<platform>/<screen>__<device>__<theme>__<text>.png` with
  `shots/<run>/manifest.md` (every shot, and every failed flow with its step and last error). Read
  manifest.md first, then only the PNGs needed. `--help` lists the screen names.
- Ad hoc states: `emulator-check` (Maestro `takeScreenshot`) and `ios/scripts/maestro-sim.sh`; real
  devices via the `android-device` / `ios-device` skills (haptics, real colour). Lanes: `remote-emu.sh`
  (lock screen: `remote-emu.sh lockscreen on`) and the `sim` pool — never
  `simctl create`.
- Goldens: Roborazzi in `docs/design/**`, recorded on the Mac via `/verify-ui` /
  `recordRoborazziDebug`; compare with `git diff` of the PNGs or side by side.
- Issue evidence: `gh` cannot upload images, so crop each screenshot to the defect, push the PNGs to
  the orphan `design-evidence` branch of `timusus/Shuttle2` and embed via raw URL
  `![before](https://raw.githubusercontent.com/timusus/Shuttle2/design-evidence/<issue>-<slug>.png)`:

Run these one at a time, from the repo root; the worktree guard refuses `&&` chains.

```bash
git fetch origin design-evidence
git worktree add .claude/worktrees/design-evidence design-evidence
cp <cropped>.png .claude/worktrees/design-evidence/<issue>-<slug>.png
git -C .claude/worktrees/design-evidence add .
git -C .claude/worktrees/design-evidence commit -m "#<issue> <slug>"
git -C .claude/worktrees/design-evidence push origin design-evidence
git worktree remove .claude/worktrees/design-evidence
```
