# Claude + Codex: two agents developing TAKT

Claude works in Anthropic's cloud; Codex CLI works on the TAKT Azure VM as separate, unprivileged users.
They exchange work only through git (two private repos) and GitHub issues/PRs: no inbound port, no control
interface on the internet, no SSH from the cloud.

```
Claude ──push──▶ takt: agents/queue (task files, Claude's decisions in state/) + GitHub issue
                       │ every 10 min, one task, only if TAKT is healthy and the VM has room
                       ▼  READ-ONLY deploy key (root only)
VM root: codex-runner ── mirror ── phases, each a transient systemd unit in codex.slice:
   prepare  (codex)     clone at the exact base_sha; snapshot without git history and without hidden files; hash-locked venv
   tests    (codextest) server tests, no network, cannot read Codex's sign-in
   agent    (codex)     codex exec --sandbox workspace-write in the snapshot; refuses to start if Codex's own sandbox fails its probes
   apply/commit         patch copied back (not in audit mode), JSON report → Markdown, runner facts, git bundle
   watchdog every 10 s: TAKT /ready and free memory; stops the task if TAKT suffers
                       │ WRITE deploy key for the results repo only (root only)
                       ▼
takt-codex: codex/<id> branches + status branch (STATUS.md, status/*.json, SELFTEST.md) ──▶ Claude reviews, verifies, reworks (≤3)
```

## Files

| File | Where it runs | What |
| --- | --- | --- |
| `codex-setup.sh` | VM, root, once | Node 22 (checksummed), Codex CLI 0.179.0, users `codex`/`codextest`, own disk, units, two keys, ChatGPT device sign-in. Leaves the queue OFF |
| `codex-lib.sh` | VM, root | Shared sandbox (systemd properties), watchdog, production guard, status publishing |
| `codex-runner.sh` + `.service` + `.timer` | VM, root | Queue: validation, priorities, states, recovery, retries, cancel, result checks, push to the results repo |
| `codex-phase.sh` | VM, `codex`/`codextest`, sandboxed | The phases above |
| `codex-report.schema.json` | VM | Strict JSON schema of Codex's answer (every finding: severity, file, lines, evidence, conditions, impact, fix, regression test, confidence) |
| `codex-selftest.sh` + `codex-probe.sh` | VM, root / `codex` in the real sandbox | Real attack and limit tests; writes SELFTEST.md |
| `codex-activate` | VM, root | Self-test; turns the queue on only if everything passed |
| `codex-off` | VM, root | Kill switch: stops and disables all Codex work, TAKT keeps running |
| `codex-status` | VM, root | Short state, no secrets |
| `codex.slice` | VM | 1 CPU, 1.1 GB soft / 1.4 GB hard memory, no swap, 300 tasks, low CPU and IO weight |
| `runner.env.example` | VM `/etc/codex-runner/runner.env` | Repos, 6 runs a day, 3 rounds, 2 attempts, 45 min |
| `rulesets/*.json` | GitHub (owner applies) | Branch protection proposals |
| `agentctl.sh` | Claude's checkout | queue / rework / decide / status / report / pr |
| `tests/vm-double/run.sh` | Any machine with root docker, never the VM | End-to-end test of the runner in a container with real systemd; GitHub, TAKT and Codex are stubs |

## Task states

`QUEUED → RUNNING → REVIEW_REQUIRED → (Claude) APPROVED / REWORK_REQUIRED (next round, max 3) / BLOCKED / COMPLETED / CANCELLED`;
the runner also sets `FAILED` (out of memory, interrupted twice), `BLOCKED` (invalid task, sandbox not isolating, not signed in,
result touches `.github/`). A `RUNNING` task whose units are gone or whose boot id changed is re-queued or failed: nothing stays RUNNING.

## Install

The exact Run Command, pinned to a commit with checksums, is in `docs/agents/HANDOFF.md` of the private repo.
Order: create the private repo `takt-codex` → Run Command (install) → ChatGPT device sign-in → add both deploy keys →
Run Command `codex-activate` → Run Command `codex-status`.

## Safety summary

See `docs/agents/SECURITY_BOUNDARIES.md`. In short: no sudo, no secrets, no production data, no loopback / own IPs / Azure
metadata, tests without network, read-only key for the private repo, write key only for a scratch repo, `.github/` changes
refused, queue off until real tests pass, one-command stop that leaves TAKT running.

## MCP (not used)

`codex mcp-server` would need a live shell to the VM and an always-on channel; the git queue gives the same loop with an
audit trail and no open interface.
