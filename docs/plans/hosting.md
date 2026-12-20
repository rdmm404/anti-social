# Plan: validation, public hosting and multi-user

Milestones 5 to 8 of [the roadmap](../roadmap.md). Nothing here is built. The server runs in the homelab for one user today.

## 5. Validation and cleanup

- A week or so of daily use. Note every imperfection and try to break it: offline, airplane mode, two devices, killing the app mid-video, clearing data. Fix as I go.
- Decide whether a short video, such as a Short someone sent, can play without starting a session while still counting against the day, without opening a way around sessions.
- Stop the Python server, delete `src/anti_social/`, `tests/`, the Python project files, the root `Dockerfile` and `docker-compose.prd.yml`, and `docker-entrypoint.py`. Then the README's Run and Deploy sections are the Go server's only.

Done when a week of daily use finds nothing that makes me stop using it, and the Python server is gone.

## 6. Public deployment, still one user

Done right after the YouTube sign-in work, ahead of milestones 4 and 5 (see the roadmap).

- Move the server to Cloud Run so nothing depends on Tailscale.
- Neon Postgres on the free tier, in the same region as the server. Check its compute-hour limits against check-ins every 15 seconds while something plays.
- Rate limits, and Cloudflare in front.
- Everything in Terraform, in `infra/`: Cloud Run, Artifact Registry, Secret Manager, service accounts, Workload Identity Federation for GitHub Actions, Neon and Cloudflare DNS. State in a GCS bucket created by a small bootstrap. CI deploys new images with `gcloud run deploy`, and Terraform ignores image changes so the two don't fight.

Done when the apps and the extension work against a public URL with Tailscale off.

## 7. Multi-user and go-live prep

- Account creation and recovery from ADR 0004 (devices and pairing exist), then mark the ADR accepted or revise it. Creation costs a small proof of work and is rate limited by IP.
- Decide how long the server keeps readable watch history. ADR 0004 says it never holds one, but `watched` keeps video IDs and titles per day for the History tab.
- Move my own data into a real account.
- Self-hosting docs, the SponsorBlock credit, and whether the extension's Web Store listing goes from unlisted to public.

Done when someone else can make an account, pair a device, and be held to their own budget.

## 8. Share it

Not planned yet.
