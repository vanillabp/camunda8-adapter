### A preview line is never released, only published as a snapshot

This entry narrows decision 31 and decision 114. Both say that a release waits for every current
line, the preview line included. From now on a release waits for the GA lines only, and it never
publishes the preview line.

A preview line is a line whose `line-*` profile sets `camunda8.line.preview`. It is built against
a pre-release of the next Camunda minor. Such a line gets its snapshot like every other line, and
nothing more. It goes into a release only when Camunda releases that minor and the property goes
away. Until then nothing on Maven Central carries an alpha of Camunda, and nobody can take such a
version into production by mistake.

**What a release publishes.** `bin/release-lines.sh` reads the `line-*` profiles of the POM and
leaves out every line for which `bin/line-preview.sh` prints `true`. It says in the log which line
it left out and why. The job `discover` of `deploy.yaml` uses that list, and so do the check of
the versions on Maven Central and every build after it. So a release train gets no bundle of the
preview line either. No input puts the line back. If the script cannot tell whether a line is the
preview line, the release stops.

**A red preview line does not stop the release of the GA lines.** It is not published, so it has
nothing to prove there. Its job in `line-matrix.yaml` carries `continue-on-error`, so a broken
preview line leaves the run green, and `release-versions.sh commit-is-green` reads the run. The
night still reports the break: the job writes its real result into the file which the job
`ga-lines` reads, and the two issue workflows count the failed steps of a job as well as its
conclusion. The Business Cockpit's Camunda 8 extension works the same way.

**The snapshot of a preview line has no `alpha` in its name.** It is
`<next version>-<line>-SNAPSHOT`, for example `2.2.0-8.11-SNAPSHOT`, like every line. The client
pin in the POM says which pre-release is inside.

There is no preview line today, so nothing a release does changes until the line of the first
8.11 pre-release is added.

Places which rely on this entry:

- `bin/release-lines.sh`
- `.github/workflows/deploy.yaml`, the jobs `commit-is-green`, `discover` and `version`
- `.github/workflows/line-matrix.yaml`, the head comment, `continue-on-error` of the job `line`,
  and the comments of `lines-verified` and `ga-lines`
- `.github/workflows/release-lines-issue.yaml` and `.github/workflows/preview-line-issue.yaml`,
  where they count the failed steps
- `.github/workflows/checks.yaml`, the step "A release leaves the preview line out" and the comment
  of `line-pins-verified`
- `README.md`, the table of channels, "Version ordering, and why Renovate does not use maven
  versioning", "What CI runs" and "Release and CI plumbing"

