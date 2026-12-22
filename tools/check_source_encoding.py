"""Reject invalid UTF-8 and known mojibake in first-party UI sources."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
bad_sequences = [c.encode('utf-8').decode('cp1252') for c in
                 ('\u00b7', '\u2026', '\u2019', '\u2022', '\u2013', '\u2014')]
bad_sequences.append('\ufffd')
count = 0
for folder in ('app/src/main/java', 'app/src/main/res'):
    for path in (ROOT / folder).rglob('*'):
        if path.suffix not in ('.java', '.xml'):
            continue
        source = path.read_text(encoding='utf-8')
        for line_number, line in enumerate(source.splitlines(), 1):
            if any(bad in line for bad in bad_sequences):
                raise SystemExit(f'Corrupted text: {path.relative_to(ROOT)}:{line_number}')
        count += 1
print(f'UTF-8 validation passed: {count} source/resource files')
