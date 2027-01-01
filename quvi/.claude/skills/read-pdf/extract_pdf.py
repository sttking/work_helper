#!/usr/bin/env python3
"""Extract text from a PDF file using pymupdf."""

import argparse
import sys

import fitz


def parse_pages(spec: str, total: int) -> list[int]:
    """Parse page spec like '1-5' or '1,3,5' into 0-based indices."""
    pages = set()
    for part in spec.split(","):
        part = part.strip()
        if "-" in part:
            start, end = part.split("-", 1)
            start = max(1, int(start))
            end = min(total, int(end))
            pages.update(range(start - 1, end))
        else:
            p = int(part) - 1
            if 0 <= p < total:
                pages.add(p)
    return sorted(pages)


def main():
    parser = argparse.ArgumentParser(description="Extract text from PDF")
    parser.add_argument("pdf_path", help="Path to PDF file")
    parser.add_argument("--pages", help="Page range: '1-5' or '1,3,5'")
    args = parser.parse_args()

    try:
        doc = fitz.open(args.pdf_path)
    except Exception as e:
        print(f"Error opening PDF: {e}", file=sys.stderr)
        sys.exit(1)

    total = len(doc)
    if args.pages:
        indices = parse_pages(args.pages, total)
    else:
        indices = list(range(total))

    for i in indices:
        print(f"--- PAGE {i + 1}/{total} ---")
        print(doc[i].get_text())

    doc.close()


if __name__ == "__main__":
    main()
