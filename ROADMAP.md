# Roadmap — Moon+ Reader Pro feature parity (clean-room)

The tutor is used to Moon+ Reader on her Samsung Galaxy Tab A9+. The goal
is to bring the useful Moon+ Reader Pro reading/annotation features into
Assignment Checker over time, implemented clean-room from public feature
lists (no Moon+ code, assets, or branding). v1.0.0 shipped first so she
can start checking assignments with reliable close/exit-and-resume;
reader-parity extras follow in phases and must not destabilise marking.

Note: assignments are mostly **handwritten scanned PDFs**. Features that
need machine-readable text (search, dictionary, translation, TTS) cannot
work on handwriting until OCR is added; they work only on typed PDFs.

## Already in v1.1.0

- Simple bookshelf home (+ Add assignment, tap to open/resume); search,
  filters, backup and settings hidden behind one menu
- Full-screen page reader: **swipe left/right** to turn pages, tap
  centre for slim bars, pinch zoom; continuous-scroll, zoom lock,
  thumbnails and bookmarks in reading settings
- **First details page** (student/class/subject/title/date/marks/
  status/feedback) before the assignment pages, exported as page 1;
  rubric, reference check, AI-use checklist and verse lookup collapsed
  under "More details"
- **Email attachment import**: Open with / Share a PDF or page photos
  from Gmail/email straight into the app, landing on the details page
- Highlight, underline, pen marks, tick/cross stamps, pinned numbered
  comments (Gboard Malayalam/English handwriting converts to typed text)
- Annotation/comment list with jump-to-page/pin; share corrected PDF via
  Android share sheet; save to Download/AssignmentChecker
- Night and sepia reading themes
- Autosave drafts in app-private storage (close/exit and resume),
  draft backup export/import as a file
- Biblical rubric/marks/feedback, Malayalam verse lookup (online),
  AI-use indicators checklist (internal, excluded from student export)
- In-app OTA updates against GitHub Releases (v1.2.0: Update now/Later
  with snooze, download progress, package/version/certificate
  verification before install, retry on failure)
- Drag-area comments + final blank All-comments page (v1.2.0)

## Next phases (planned, not yet included)

### Reading comfort
- Dual-page landscape mode
- Auto-scroll modes (speed control, pause on touch)
- Reading ruler (highlight band following the current line/paragraph)
- Page-flip animations (optional, off by default for marking)
- Volume-key page turning
- Tap-zone / gesture customization (e.g. tap edges to change page)
- More themes and font choices/sizes for the reader chrome

### Annotation & documents
- Annotation export (comments/highlights list as text/PDF)
- PDF form filling
- DOCX / TXT / EPUB import, if the tutor actually needs them
- Text search and table-of-contents for typed PDFs

### Language tools (typed PDFs first; handwriting needs OCR)
- Dictionary and translation lookup on selected typed text
- Text-to-speech for typed text; OCR pipeline before TTS/search/
  dictionary can work on handwritten scans

### Tutor workflow
- Reading/checking statistics (assignments per day, time per assignment)
- App password / biometric lock for the library

## Explicitly not planned (needs a user decision first)

- OPDS / online book catalogs
- MOBI / AZW3 / DJVU / CBZ comic and ebook formats
- Dropbox/WebDAV cloud sync — student assignments and comments stay on
  the tablet for privacy; any cloud sync needs an explicit decision
- Shake-to-speak and other novelty controls
