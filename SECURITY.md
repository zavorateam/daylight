# Security Policy

## Supported release

Security fixes are prepared against the current `main` branch and the latest published Daylight Clock release.

## Reporting a vulnerability

Do not report exploitable vulnerabilities in public issues or discussions. Use GitHub's private vulnerability reporting for this repository (Repository → Security → Advisories → Report a vulnerability). Include the affected version/commit, reproduction steps, impact and any relevant logs with secrets removed.

The maintainers will acknowledge a report, coordinate a fix and publish an advisory after a mitigation is available. Do not include access tokens, private keys, passwords or personal data in a report.

## Release security controls

The CI pipeline runs CodeQL for Java/Kotlin and GitHub Actions, Gitleaks over the source tree and Git history, OSV Scanner, Trivy filesystem/SBOM scans, zizmor, actionlint, dependency review and Android instrumentation tests. OpenSSF Scorecard runs on the default branch and weekly. Dependabot checks Gradle and GitHub Actions dependencies weekly.

Production releases are restricted to the exact `v0.911.2026` tag and the protected `production-signing` environment. The production upload key must be stored only as environment-level secrets; CI validation keys are ephemeral and are never release signing identities.
