# Claude + Codex: two agents developing TAKT

Claude works in Anthropic's cloud; Codex CLI works on the TAKT Azure VM as a separate, unprivileged user.
They exchange work only through git branches of the private repo and GitHub issues/PRs — no inbound port,
no control interface on the internet, no SSH from the cloud.

```
Claude (cloud) ──push──▶ agents/queue (task files) + GitHub issue
                                   │  every 10 min, one task
                                   ▼
VM root timer codex-runner ──fetch (deploy key, root only)──▶ mirror ──clone──▶ /srv/codex (user codex)
   │                      systemd sandbox: no prod data, no secrets, no 127.0.0.1, 1 CPU, 1.4 GB, own disk
   │                      codex exec → report + changes; runner runs server tests itself
   ◀── git bundle (data only) ──┘
   └──push──▶ codex/<id>  ──▶ Claude: report, verify, fix, rework (max 3) ──▶ draft PR ──▶ owner decides
```

## Files

| File | Where it runs | What |
| --- | --- | --- |
| `codex-setup.sh` | VM, root, once | Node 22 (checksummed), Codex CLI (pinned), user `codex`, its own disk, limits, units, deploy key, ChatGPT device sign-in |
| `codex-runner.sh` + `.service` + `.timer` | VM, root | One queued task per run, validation, sandboxed run, result checks, push to `codex/<id>` only |
| `codex-task.sh` | VM, user `codex`, sandboxed | Worktree, `codex exec`, server tests before/after, report facts, commit, bundle |
| `codex.slice` | VM | CPU 100 % of one core, memory 1.4 GB hard, 300 tasks, low IO weight |
| `runner.env.example` | VM `/etc/codex-runner/runner.env` | Limits: 6 runs a day, 3 rounds, 45 min |
| `agentctl.sh` | Claude's checkout | queue / rework / status / report / pr |

## Install (owner, Azure portal › VM › Run command › RunShellScript)

The exact command, pinned to a commit with checksums, is in `docs/agents/HANDOFF.md` of the private repo
(and in Claude's report). It downloads these files from the public mirror, checks SHA-256 and runs `codex-setup.sh`.
The output shows:

1. a ChatGPT link and a one-time code — open it, sign in to ChatGPT, enter the code (valid ~15 min);
2. a public SSH key — add it at GitHub › titovmykhailo/takt › Settings › Deploy keys, with write access;
3. then one more Run command: `systemctl enable --now codex-runner.timer`.

Check later (Run command): `codex-env runuser -u codex -- codex login status; systemctl list-timers codex-runner.timer; tail -20 /var/lib/codex-runner/runner.log`.

## Safety summary

- Codex has no sudo, no root, no GitHub credentials, no OpenAI API key; it signs in with the owner's ChatGPT account.
- Hidden from it: `/var/lib/takt`, `/var/backups`, `/etc/takt`, `/opt/takt`, `/etc/caddy`, `/var/lib/caddy`, `/etc/ssh`, `/root`, `/home`, `/var/log`, `/etc/codex-runner`.
- Network: no `127.0.0.1`/`::1` (the TAKT API trusts loopback as admin) and no `169.254.169.254` (Azure metadata); DNS stub allowed.
- The runner pushes only `codex/<id>`, never force; refuses results touching `.github/`, results not built on the task's base, bundles over 30 MB.
- Residual risk: the deploy key can write any branch of the repo (GitHub has no per-branch deploy keys, and branch rules
  on a free private repo are limited). Only root on the VM holds it. Protect `main` with a ruleset if your plan allows.
- Stop everything: `systemctl disable --now codex-runner.timer`. Remove: also `codex-env runuser -u codex -- codex logout`, delete the deploy key on GitHub.

## MCP (optional, not used)

`codex mcp-server`/`codex app-server` can expose Codex to another agent over stdio. It needs a live shell to the VM
(SSH), which Claude's cloud does not have, and an always-on channel; the git queue gives the same loop with an audit
trail and no open interface. Revisit if Claude ever runs on a machine with SSH to the VM.
