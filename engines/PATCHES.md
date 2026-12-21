# Changes to the vendored trees

`engines/VENDOR.lock` pins each engine at its upstream commit, and `tools/verify_vendor.py` checks the tree as it was
imported (tag `vendor-import`). Every change made to a vendored file after that is listed here, with the patch that
made it, so an upstream update knows what to carry over. New files Allulator adds sit in `engines/<engine>/allulator/`
and are not listed.

| Patch | File | Change | Why |
|---|---|---|---|
| P03 | `mac/android-app/CMakeLists.txt` | `RUNTIME_DIR` is `../runtime`, was `../../runtime` | The path pointed outside the repository. Upstream builds with `tools/build_apk.py`, which swaps `${RUNTIME_DIR}` for the right folder itself, so its CMake build was never run. |
