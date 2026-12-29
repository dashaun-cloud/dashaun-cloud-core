# ADR 0005 · Centralized verification and delivery

Status: Accepted

Tetsube runs the factory development checkout, editing, validation, commit and PR creation. Every author follows the same repository checks and delivery pipeline. GitHub Actions performs its own checkout and build for publication.

Keep the current Hugo deployment in place for Factory 001. A second publisher would duplicate credentials and create races. Core records the workflow run, merged revision, smoke result and recovery evidence.

Maintain reusable workflows in dashaun-cloud/.github. Use small versioned callers in consuming repositories. Test parity and rollback before switching a site. Keep a single active publisher per site.
