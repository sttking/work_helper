---
name: read-pdf
description: "Extracts text from a PDF file. Use when: read pdf, extract pdf text"
---
# PDF Text Extractor

Extract text from a PDF downloaded via WebFetch or from a local PDF file.

## Dependencies

- **pymupdf**: installed in the repository's `.venv/bin/python` (commands below run from the repository root)
- It is declared in `docs/research/requirements.txt`, so if the venv is missing it, restore
  the whole set rather than this one package (the venv has no pip — use uv):
  `uv pip install -r docs/research/requirements.txt --python .venv/bin/python`

## Usage

### Reading a local PDF file

```bash
.venv/bin/python .claude/skills/read-pdf/extract_pdf.py "<pdf_path>"
```

### Specifying a page range

```bash
# Pages 1-10 only
.venv/bin/python .claude/skills/read-pdf/extract_pdf.py "<pdf_path>" --pages 1-10

# Specific pages
.venv/bin/python .claude/skills/read-pdf/extract_pdf.py "<pdf_path>" --pages 1,3,5
```

### Handling a PDF downloaded via WebFetch

When WebFetch saves a PDF as binary, the result shows the saved path:
```
[Binary content (application/pdf, ...) also saved to /path/to/file.pdf]
```

Pass this path to `extract_pdf.py`.

## Output

- Text is printed per page with a `--- PAGE N ---` separator
- Default: prints all pages
- The `--pages` option can limit the range
