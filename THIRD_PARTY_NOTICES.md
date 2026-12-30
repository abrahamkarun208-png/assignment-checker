# Third-party notices

Assignment Checker bundles the following open-source components in the
APK (`assets/vendor/`, `assets/fonts/`) so the core marking workflow
works offline. Full license texts are in `assets/licenses/`.

| Component | Version | License | Used for |
|---|---|---|---|
| [PDF.js](https://github.com/mozilla/pdf.js) (Mozilla) | 3.11.174 | Apache License 2.0 | Rendering student assignment PDFs |
| [jsPDF](https://github.com/parallax/jsPDF) | 2.5.1 | MIT | Generating the corrected PDF export |
| [Libre Franklin](https://github.com/googlefonts/Libre-Franklin) | Google Fonts | SIL Open Font License 1.1 | UI font (latin subset) |
| [Noto Sans Malayalam](https://github.com/notofonts/malayalam) | Google Fonts | SIL Open Font License 1.1 | Malayalam UI/comment/verse text (malayalam + latin subsets) |
| [Source Serif 4](https://github.com/adobe-fonts/source-serif) | Google Fonts | SIL Open Font License 1.1 | Serif headings (latin subset) |

License files:

- `assets/licenses/pdfjs-LICENSE.txt` (Apache 2.0)
- `assets/licenses/jspdf-LICENSE.txt` (MIT)
- `assets/licenses/libre-franklin-OFL.txt` (SIL OFL 1.1)
- `assets/licenses/noto-sans-malayalam-OFL.txt` (SIL OFL 1.1)
- `assets/licenses/source-serif-4-OFL.txt` (SIL OFL 1.1)

Bible verse text is fetched online at lookup time from freely licensed
sources (Indian Revised Version Malayalam, CC BY-SA 4.0; Sathyavedapusthakam
1910; KJV; WEB) and is labelled with its translation in the app. No verse
text is bundled in the APK, and verse lookup needs an internet connection.
Student assignments and comments never leave the tablet.
