# Security Scanning Guide

How to scan this project for known vulnerabilities, leaked secrets, insecure code and Docker image problems, using free tools.

| Tool | What it checks |
|---|---|
| [OSV-Scanner](https://google.github.io/osv-scanner/) | Known vulnerabilities in dependencies |
| [Betterleaks](https://github.com/betterleaks/betterleaks) (v2) | Secrets in current files and git history |
| [Semgrep CE](https://semgrep.dev/docs/) | Insecure patterns in your own code |
| [Hadolint](https://github.com/hadolint/hadolint) | Mistakes in the Dockerfile |
| [Trivy](https://trivy.dev/) | Vulnerabilities and secrets inside a built image |

## 1. Install

You also need Git and Docker.

**macOS or Linux, with Homebrew**

```bash
brew install osv-scanner betterleaks semgrep hadolint trivy
```

**Windows, or without Homebrew**

| Tool | How to install |
|---|---|
| OSV-Scanner | `winget install Google.OSVScanner`, or the [releases page](https://github.com/google/osv-scanner/releases) |
| Betterleaks | `go install github.com/betterleaks/betterleaks/v2@latest` |
| Semgrep | `pipx install semgrep` |
| Hadolint | [Releases page](https://github.com/hadolint/hadolint/releases) |
| Trivy | [Installation page](https://trivy.dev/latest/getting-started/installation/) |

**Check the versions**

```bash
osv-scanner --version
betterleaks -V
semgrep --version
hadolint --version
trivy --version
```

- **Betterleaks must be v2.** Some package managers may still supply v1, which uses different commands.
- **Never use Trivy 0.69.4, 0.69.5 or 0.69.6.** These were malicious releases from a March 2026 attack. Use a current official release.

## 2. Quick start

Run these from the project's root folder. Replace `myapp:latest` with your image name.

```bash
osv-scanner scan source -r .                 # vulnerable dependencies
betterleaks git --redact .                   # secrets in git history
betterleaks fs --redact .                    # secrets in current files
semgrep scan --config p/default --error .    # insecure code patterns
hadolint Dockerfile                          # Dockerfile mistakes

docker build -t myapp:latest .
trivy image --scanners vuln,secret --severity HIGH,CRITICAL --exit-code 1 myapp:latest
```

Each command exits with a non-zero code when it finds a problem, so it can fail a CI job. An error, such as a missing file, also gives a non-zero code, so read the output.

## 3. Using each tool

### OSV-Scanner: dependencies

```bash
osv-scanner scan source -r .                               # whole project
osv-scanner scan source -r --format json . > osv.json      # JSON report
```

It reads lockfiles such as `package-lock.json`, `poetry.lock` and `go.mod`. If it finds no packages, check that your lockfiles exist.

**To fix:** upgrade the package to the fixed version, then scan again.

### Betterleaks: secrets

```bash
betterleaks git --redact .              # full git history
betterleaks fs --redact .               # current files, including untracked ones
git diff --cached -U0 | grep '^+' | betterleaks stdin --redact   # only lines you are about to commit
```

`--redact` hides the secret values in the output.

> **Take care with `-v`.** In v2 it means *validate*, not *verbose*: it tests the secrets it finds against the live service. Only use it on credentials you are authorised to test.

**To fix:** see [If you find a real secret](#4-if-you-find-a-real-secret).

### Semgrep: your own code

```bash
semgrep scan --config p/default .                              # general rules
semgrep scan --config p/python --config p/javascript .         # rules for a language
semgrep scan --config p/default --json-output=semgrep.json .   # JSON report
```

It downloads its rules, so it needs internet access. Without `--error`, it exits with code 0 even when it finds problems.

Semgrep may send usage metrics when it uses online rules. Add `--metrics=off` to turn this off.

**To fix:** read the message for each finding and check whether untrusted input can reach that line.

### Hadolint: Dockerfile

```bash
hadolint Dockerfile
hadolint --failure-threshold error Dockerfile    # fail only on errors
```

**To fix:** look up the rule code, such as `DL3008`, in the [Hadolint rules list](https://github.com/hadolint/hadolint#rules).

### Trivy: Docker image

```bash
trivy image myapp:latest                                              # everything
trivy image --severity HIGH,CRITICAL --ignore-unfixed myapp:latest    # serious and fixable
trivy image --format json --output trivy.json myapp:latest            # JSON report
```

Rebuild the image before scanning, or you will scan an old version. The first run downloads a vulnerability database.

**To fix:** update the base image first, since many findings usually come from there. Then update your own packages.

## 4. If you find a real secret

1. **Revoke or replace it immediately** with the service that issued it.
2. Check that service's logs for use you don't recognise.
3. Move the new value to an environment variable or a secrets manager.
4. Remove the old value from the code. Rewrite the git history if needed, after agreeing it with your team.

Deleting the line alone is not enough, because the secret stays in git history. The same applies to Docker: a secret deleted in a later step stays in the earlier image layer. Use `RUN --mount=type=secret` for secrets needed during a build.

## 5. Ignoring false positives

Ignore a finding only after checking it, and record why.

| Tool | How to ignore a finding |
|---|---|
| OSV-Scanner | Add it to `osv-scanner.toml` (example below) |
| Betterleaks | Put `betterleaks:allow` in a comment on that line |
| Semgrep | Put `nosemgrep: rule-id` in a comment on that line; list files to skip in `.semgrepignore` |
| Hadolint | Put `# hadolint ignore=DL3008` on the line above |
| Trivy | Add the CVE ID to `.trivyignore` |

```toml
# osv-scanner.toml
[[IgnoredVulns]]
id = "GHSA-xxxx-xxxx-xxxx"
effectiveUntil = 2027-03-31
reason = "We do not use the affected function"
```

## 6. Block secrets before each commit

This repository ships the hook in `.githooks/pre-commit`. Turn it on once per clone:

```bash
git config core.hooksPath .githooks
```

It scans only the lines you are adding, so a commit that removes a secret is not blocked. Betterleaks v2.0.3 has no `git --staged` option, so the hook pipes the staged diff into `betterleaks stdin`. If Betterleaks is not installed, the hook prints a warning and lets the commit through, and CI still scans every pull request.

## 7. When to run each scan

| When | What to run |
|---|---|
| Every commit | Betterleaks on staged changes |
| Every pull request | OSV-Scanner, Betterleaks, Semgrep, Hadolint |
| Every image build | Trivy |
| Daily or weekly | OSV-Scanner, and Trivy on deployed images |

Repeat scans matter because new vulnerabilities are published after you release.

## 8. Good to know

- **Don't commit scan reports.** They can reveal secrets and weaknesses. Add `osv.json`, `semgrep.json` and `trivy.json` to `.gitignore`.
- **These tools don't look for personal data**, such as names, phone numbers or health records.
- **A clean scan doesn't prove the code is secure.** Code review and testing are still needed.

## 9. In this repository

The workflow `.github/workflows/security-scan.yml` runs all five tools. Each tool is a pinned release, and the download is checked against its published SHA-256.

| Event | What happens |
|---|---|
| Pull request to `staging` or `main` | All scans run, and a failure blocks the merge once branch protection requires the checks |
| Push to `staging` | All scans run |
| Push to `main`, or a manual production deploy | **Production CD runs every scan first. The deploy job starts only if all of them pass** |
| Mondays 03:30 UTC | All scans run, to catch vulnerabilities published after release |

Accepted dependency findings are listed in `osv-scanner.toml`, each with a reason and an `effectiveUntil` date. After that date the scan fails again. Fix the finding or review it again; do not just move the date.

Before any image build or image scan, run `./mvnw -B clean package -DskipTests` and check that `target/rightpath.jar` exists. Otherwise the image can carry a stale jar.
