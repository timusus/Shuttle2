---
paths:
  - ".claude/land.conf"
  - "support/scripts/land-verify"
  - "support/scripts/full-verify*"
---

# Landing and full verify

- **`land` is the only route to `main`** (`land --help`; config `.claude/land.conf`); the one exception is the release commit
  made by the deploy skill, which it pushes directly. Queue an approved branch from the landing
  worktree, `.claude/worktrees/landing` (create it once with `git worktree add --detach .claude/worktrees/landing origin/main`):
  `land --queue <branch>[:N]`, where N is the issue to close once the branch lands. `land --queue-status` shows progress. To
  watch one land, `detach start land --cwd .claude/worktrees/landing -- land <branch>...`, then `detach wait land`; never twice
  for the same batch.
- **The verify is light** (`support/scripts/land-verify`; its header lists the phases and `LAND_*` knobs). It is the only place
  that runs the architecture tests, the dependents' test compile and the iOS build, so workers don't. iOS phases run only when
  the batch's paths reach iOS.
- Landing never installs on the test iPhone (`ios-device.md`).
- **Full verify.** `support/scripts/full-verify.sh` (via `detach start full-verify -- ...`) runs the whole suites at
  `origin/main` and records the sha as the watermark; `--status` shows how far main is past it. After each land
  `full-verify-catchup` starts one when main is far enough past, and `/deploy-android` runs it before tagging if the watermark
  isn't the release commit.
- **Worker worktrees.** `worktree-pool lease <name>` (devtools) hands out a warm reusable slot, `.claude/worktrees/pool-<k>`,
  discarding tracked and untracked non-ignored files in it; `land` releases it. When every slot stays leased it exits 3 after a
  wait, and the caller uses a plain new worktree.
