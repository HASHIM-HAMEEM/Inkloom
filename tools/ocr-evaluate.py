#!/usr/bin/env python3
"""Evaluate actual local OCR outputs; does not run recognition or download models.
Input JSONL: {"language":"en|ar|ur", "reference":"...", "prediction":"..."}.
NFC normalization only: case, punctuation and Arabic/Urdu diacritics remain significant.
"""
import argparse
import json
import unicodedata


def distance(a, b):
    if len(a) < len(b):
        a, b = b, a
    row = list(range(len(b) + 1))
    for i, x in enumerate(a, 1):
        new = [i]
        for j, y in enumerate(b, 1):
            new.append(min(new[-1] + 1, row[j] + 1, row[j - 1] + (x != y)))
        row = new
    return row[-1]


def evaluate(rows):
    groups = {}
    for number, item in enumerate(rows, 1):
        language = item['language']
        if language not in ('en', 'ar', 'ur'):
            raise ValueError(f'Row {number}: unsupported language')
        ref, pred = (unicodedata.normalize('NFC', item[key]) for key in ('reference', 'prediction'))
        if not ref.strip():
            raise ValueError(f'Row {number}: reference must contain text')
        group = groups.setdefault(language, dict(pages=0, character_errors=0, characters=0, word_errors=0, words=0))
        group['pages'] += 1
        group['character_errors'] += distance(ref, pred)
        group['characters'] += len(ref)
        group['word_errors'] += distance(ref.split(), pred.split())
        group['words'] += len(ref.split())
    if not groups:
        raise ValueError('No OCR results supplied')
    for group in groups.values():
        group['CER'] = group['character_errors'] / group['characters']
        group['WER'] = group['word_errors'] / group['words']
    return groups


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('results', help='JSONL containing human reference and actual on-device OCR output')
    args = parser.parse_args()
    with open(args.results, encoding='utf-8') as source:
        print(json.dumps(evaluate(json.loads(line) for line in source if line.strip()), ensure_ascii=False, indent=2))
