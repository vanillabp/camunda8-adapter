### The preview line is built at night only, and a pull request never builds it

Decided by the maintainer on 2026-12-21, when the line 8.11 was added as the preview line. This
entry changes a part of decision 42 and a sentence of decision 52. Decision 42 says that the
preview line is built on every pull request and decides none of them. Decision 52 says that the
8.11 preview line makes a pull request run four cluster builds. Both are no longer true.

**What a pull request builds.** `checks.yaml` still calls `line-matrix.yaml` without a condition,
and the matrix still builds every GA line against its own cluster. The job `discover` of the matrix
leaves out the line for which `bin/line-preview.sh` prints `true` when the checks of a pull request
call it. A called workflow carries the name of its caller, so `github.workflow` is `Release lines`
only where the workflow runs on its own: at night, dispatched by `vanillabp/ops`, or started by
hand. Only such a run builds the preview line. The rest of decision 42 stands: a pull request waits
for every GA line.

**Why.** A preview line is built against an alpha of the next Camunda minor. An alpha cluster has
bugs which this adapter cannot fix. Decision 42 already kept such a bug from failing a pull
request, but the red job of the preview line still sat on every pull request and cost a cluster
run. A bug of the alpha cluster belongs in the README, not in front of somebody who needs a fix on
a released line.

**The price.** A change which only the preview line's source tree sees, and a pull request which
moves the pin of the preview line, are tested only by the next night. Whoever needs the answer
earlier starts `Release lines` by hand on the branch. The API identity check of a pull request
compares the GA lines only, the ones `bin/release-lines.sh` names. So the night compares the public
API of the preview line with the current GA line, as a step of the preview line's job.

**What went with it.** `preview-line-issue.yaml` opened an issue for a preview line which broke on
a pull request. A pull request no longer builds that line, so the workflow and its job in
`checks.yaml` are gone. The nightly issue of `release-lines-issue.yaml` is the report of a red
preview line. That issue carries the label `preview-line` next to `release-lines`, and the issue
of a GA line never does: `release-lines-issue.yaml` asks `bin/line-preview.sh`. A red preview line
is work in progress and blocks nothing, also no release of the other lines, so whoever works
through red nights skips an issue with that label. Decision 115 lists `preview-line-issue.yaml` among the places which rely on it; that
place no longer exists.

**The snapshot.** The job `snapshot` of `deploy-to-github-packages.yaml` publishes the preview line
like every line, and its job of the preview line carries `continue-on-error`. A release asks that
nothing on its commit is red, and the preview line is never released (decision 115), so an alpha
which no longer compiles must not stop the release of the GA lines.

Places which rely on this entry:

- `.github/workflows/line-matrix.yaml`, the head comment, the job `discover`, the step "The public
  API of the preview line is the one of the current GA line" and the summary of `ga-lines`
- `.github/workflows/checks.yaml`, the jobs `api-identity`, `lines` and `line-pins-verified`
- `.github/workflows/deploy-to-github-packages.yaml`, the jobs `discover` and `snapshot`
- `.github/workflows/release-lines-issue.yaml`, the head comment and the label `preview-line`
- `renovate.json`, the manager of the 8.11 pin
- `README.md`, the sections "Release lines", "How long a line lives", "What CI runs" and "Release
  and CI plumbing"
- `CONTRIBUTING.md`, the paragraph about the workflows of a pull request

