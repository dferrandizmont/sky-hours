# Public export

*[Versión en español](README.es.md)*

`python tool/publish/export_public.py HEAD /path/to/empty-folder` creates a new repository with a single commit on `main`, with no remote and no push. The destination must be empty and outside the private tree; symbolic links in its path are not accepted. You can also pass another commit or ref. It does not update an existing clone.

`allowlist.txt`, in the copy of the exporter you run, lists exact paths reviewed with `git ls-files`; new files are added explicitly after reviewing them. It includes the code, tests, tools, Gradle wrapper, licenses, public documentation, CI and both privacy policies. It leaves out the internal handoff, `release.json`, keys, the spec, the internal Play form and all of `docs/store/`. README images are listed one by one. While some do not exist yet, `--allow-missing-images` lets you skip only the missing PNGs under `docs/readme/`; any other missing file fails.

It reads the commit's blobs, not the working tree. It rejects symbolic links, submodules, forbidden paths, personal paths, key markers and references to the blocked mail provider. It checks the bytes of the files and of the public commit, and the author and committer are always Daniel Mont Ferrandiz <dev@mainshai.com>. If validation fails, an occupied destination is not replaced. The automatic checks do not replace reviewing content, licenses and images.

Uncommitted changes do not appear in an export: commit them first and repeat the check on that commit.
