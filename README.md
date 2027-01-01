# Assignment Checker — Android app

Android app for a college tutor checking mostly handwritten biblical
assignments (English/Malayalam) on a Samsung Galaxy Tab A9+ (no stylus).
She reads/checks in between times, so the app must close/exit and resume
without losing comments, marks or drafts — that is why this is an APK
with app-private storage instead of a browser tab / PWA.

**Latest release:** https://github.com/abrahamkarun208-png/assignment-checker/releases/latest

## Install (tutor's Tab A9+)

1. Download the latest `assignment-checker-vX.Y.Z.apk` from the release link above.
2. Open the downloaded APK. Android will ask permission to install apps
   from this source (browser/Files) — allow it for this install.
3. Tap **Install**. The app appears as **Assignment Checker**.
4. Open it: a simple bookshelf. Tap **+ Add assignment**, or open a
   student PDF/photo attachment straight from email (see below).
5. The **first page** is student details (name, class, subject, title,
   date, marks, status, overall feedback) — it becomes the first page
   of the exported corrected PDF.
6. **Swipe left/right** to turn pages like Moon+ Reader. Tap the centre
   for the slim bars. Big **Comment** button (or long-press a spot) drops
   a numbered pin; write the comment with Gboard handwriting. Tick/cross,
   highlight and pen are in the **Mark** menu.
7. **Export corrected PDF** saves to `Download/AssignmentChecker/`;
   **Share corrected PDF** opens the Android share sheet (WhatsApp/email).

## Open assignments from email

Student assignments arrive as email attachments. In Gmail/email, tap the
PDF or photo attachment and choose **Open with → Assignment Checker**
(or use Share → Assignment Checker; multiple page photos can be shared
together and become one assignment). The app copies the attachment into
its private storage immediately, opens the student-details first page
(filename pre-fills student/title when it looks like
`Student Name - Title.pdf`), then she swipes the pages and comments.
Closing the app mid-check is safe — reopen and resume.

### Gboard handwriting comments (Malayalam / English)

Preferred comment entry: write by hand on Google Keyboard, it converts
to typed Malayalam or English text. One-time setup on the tab:

1. Install/update **Gboard** from Play Store; set it as default keyboard:
   Settings → General management → Keyboard list and default →
   Default keyboard → Gboard.
2. Gboard settings (gear icon) → **Languages → Add keyboard → Malayalam**
   → choose **Handwriting** layout → Done. Repeat for **English
   Handwriting**.
3. In Assignment Checker, pin a comment and tap the comment box. Touch
   and hold the globe key to pick Malayalam or English handwriting, then
   write words with a finger on the blank keyboard area. Tap Space
   between words if needed, check the converted text, save the comment.

## Data-preservation rules (important)

- Closing/exiting the app is safe. Reopen and resume where she stopped;
  library, drafts, comments, marks, rubric and bookmarks autosave in
  app-private storage on the tablet.
- Updates install **over** the existing app (in-app update prompt or a
  newer APK). Never uninstall first — uninstalling deletes all saved
  assignments/comments in the app.
- Never use Settings → Apps → Assignment Checker → Storage →
  **Clear data**: that erases drafts. (Clear cache alone is safe.)
- Student PDFs and comments stay on the tablet; nothing is uploaded.
  Only Malayalam/English verse lookup and the update check use internet.
- The exported/shared corrected PDF is the permanent copy for students.
  Draft backup export/import (file) is in the app for tablet changes.

## Checking flow

Details first page -> assignment pages (swipe left/right) -> blank
**All comments** page at the end listing every tutor comment (tap one
to jump back to its page/area). Comments: tap **Comment** (or
long-press the page) and drag a finger over an area to box it, then
write the comment with Gboard handwriting (Malayalam/English); a plain
tap drops a numbered pin. In comment mode the **Comment** button turns
red and a hint bar with **Cancel** shows; drag anywhere on the page
(v1.2.1 fix for drag selection on the tablet). The exported PDF is details page, annotated
pages with pins/area boxes, then the all-comments page(s).

Duplicate protection (v1.2.2): opening/adding the same file again
(email attachment, Share, or + Add assignment) shows a warning with
**Open existing / Add another copy / Cancel**; a similar filename
gets a softer warning. Copies already in the library are badged.
Delete an assignment from its card's **⋮** menu (or in the reader/
details) — it asks to confirm and offers **Undo**.

Auto student name + linked Drive folder (v1.2.4): on import (file
picker, email/WhatsApp share, linked folder) the student name is
auto-filled on the details first page when confidently detectable —
filename patterns (`Anu Thomas - Christology.pdf`), PDF metadata, or
typed first-page text (`Name:` / `Student:` / പേര്:). A hint says
"Auto-filled from file name — check"; it never overwrites a name the
tutor typed, and handwritten scanned PDFs with no text layer are left
blank rather than guessed. Title/subject auto-fill the same way.

Linking the Google Drive folder: on the bookshelf tap **📁 Link Drive
folder** and pick the Assignments folder (created in Google Drive) in
Android's folder picker — no Google password or account sign-in inside
the app; Android's Storage Access Framework grants read access to that
one folder only, remembered across restarts. Then **Import from
linked folder** lists its PDF/photo files (subfolders included, e.g.
`1-Inbox`), marks already-imported files, and tapping one imports it
through the same duplicate-warning + auto-name flow as email
attachments. Unlink/change is beside the folder name; if access is
revoked the app asks to link again. Honest limit: whether a Drive
folder appears in the picker depends on the Google Drive app's folder
provider on the Tab A9+ — if it does not, Share the PDF from Drive or
WhatsApp to Assignment Checker instead; that path always works. The
web version cannot persist a Drive folder, so linking is Android-app
only there (auto-name still works on web).

Roll number + rescan + evaluation list (v1.2.5): a Roll number
(റോൾ നമ്പർ) field on the details page auto-extracts on import and on
Rescan all / per-file rescan from filename patterns, PDF metadata, or
typed English/Malayalam text on the first two pages; handwritten-only
rolls are marked not found for manual entry, never guessed. Rescan
covers Evaluation done assignments too, fills only missing
name/roll/title and preserves comments/marks/status. The home menu
Marks/evaluation list cross-checks all assignments sorted by roll
(missing roll/name/marks and duplicate roll+subject flags) and exports
offline Excel .xlsx or CSV (Google Sheets) to
Download/AssignmentChecker/ with share sheet.

Evaluation done (v1.2.3): a big **✓ Evaluation done** button on the
first details page and the final all-comments page marks the
assignment done (autosaved, green badge on the library card,
**↩ Reopen evaluation** to undo, marker on the exported PDF's first
page). Malayalam: ✓ മൂല്യനിർണയം കഴിഞ്ഞു.

## Updates

OTA updates are enabled. The app checks GitHub Releases at most once a
day on launch, and via **Check for app updates** at the bottom of the
bookshelf home. If a newer version exists it prompts **Update now /
Later** (English/Malayalam; Later snoozes that version for a day on
automatic checks, manual check always prompts). Update now downloads in
the background with a progress bar, verifies the downloaded APK's
package name, newer versionCode and signing certificate against the
installed app, and only then hands it to the Android installer.
Download/verification failures offer Retry; saved assignments/comments
are untouched. Installing over the current app preserves all data.
Offline/no-update checks stay silent. This uses the
`REQUEST_INSTALL_PACKAGES` permission; Android still asks the tutor to
confirm each install, so updates are one tap plus the system confirm,
never silent. Web-asset-only OTA (updating screens without an APK) is
not enabled: it would need a signed/hash-verified bundle with rollback,
so UI fixes ship as small APK updates through this same OTA flow.

## What's inside

- Package id: `in.assignmentchecker.app` (must stay stable forever)
- Version: `1.2.5` (versionCode 9). Min SDK 26, target SDK 34.
- Plain Java + WebView shell, no Gradle. The web app is bundled in
  `assets/` and served from the synthetic origin
  `https://assignmentchecker.local/` so IndexedDB/localStorage and the
  pdf.js worker work offline like in Chrome.
- pdf.js, jsPDF and fonts are vendored in `assets/vendor/` and
  `assets/fonts/` — PDF open/mark/export/comment workflow needs no
  internet. Verse lookup is online with a graceful offline message.
  See `THIRD_PARTY_NOTICES.md`.
- Export/share go through the native `window.AndroidBridge` chunked
  transfer: save to `Download/AssignmentChecker/` (MediaStore) or share
  via Android share sheet with a read-only content URI.
- Email attachment import: `ACTION_VIEW` / `ACTION_SEND` /
  `ACTION_SEND_MULTIPLE` intent filters for `application/pdf` and
  `image/*`. Attachments are copied to app-private `imports/` storage
  immediately and handed to the web app in ≤512 KB base64 chunks via
  `AndroidBridge.getPendingImport()` / `getPendingImportChunk()`; the
  page clears them with `clearPendingImport(id)` only after a
  successful import, so failures retry and reloads never duplicate.
- Permissions: `INTERNET` + `ACCESS_NETWORK_STATE` (verse lookup,
  update check), `REQUEST_INSTALL_PACKAGES` (in-app updates). No
  storage permission; the system file picker grants per-file access.
- `allowBackup=false`: drafts are not copied to cloud backup.
- Moon+ Reader Pro feature-parity plan: see `ROADMAP.md`.

## Build

Toolchain: `~/workspace/.android-build` (JDK 17 + Android SDK), same
pattern as `android-expense-tracker/build.sh`.

```bash
cd ~/workspace/android-assignment-checker
./build.sh            # debug-signed APK for testing
RELEASE=1 ./build.sh  # release-signed APK for the tutor / GitHub
# Output: build/assignment-checker.apk
```

Signing keys live **outside** this repo in `~/.assignment-checker-keys/`
(`release.keystore` + `release.keystore.pass`, chmod 600) and must
never be committed. Losing the release key ends updateability without
data loss, so back it up somewhere safe and private.

## Release process

1. Bump `versionName`/`versionCode` in `AndroidManifest.xml`.
2. `RELEASE=1 ./build.sh` and verify `BUILD_OK` + `apksigner verify`.
3. Commit and push to `main`.
4. Create a GitHub Release `vX.Y.Z` with the APK asset named
   `assignment-checker-vX.Y.Z.apk`. The in-app updater reads
   `releases/latest`, so the newest release must carry the APK asset.
5. Never uninstall on the tutor's tab to test an update; install over.
