#!/usr/bin/env python3
"""Writes the phone's translations from scripts/i18n/talk.py and common.py into backend/src/main/resources/i18n/.

    python3 scripts/i18n/build.py           # write the files
    python3 scripts/i18n/build.py --check   # also list the talk's texts that have no translation yet

A text with no translation stays in English on the phone, so a slide added or reworded shows in English until its
line is added to talk.py.
"""
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
OUT = os.path.join(ROOT, 'backend', 'src', 'main', 'resources', 'i18n')
sys.path.insert(0, HERE)
from talk import T  # noqa: E402
from common import C  # noqa: E402


def normal(text):
    return ' '.join(text.split())


def write(name, rows):
    for i, lang in ((1, 'fr'), (2, 'ar')):
        table = {}
        for row in rows:
            if row[i] is None:
                continue
            key = normal(row[0])
            if key in table and table[key] != row[i]:
                sys.exit(f'{name}: two {lang} translations for "{key}"')
            table[key] = row[i]
        path = os.path.join(OUT, f'{name}.{lang}.json')
        with open(path, 'w', encoding='utf-8') as f:
            json.dump(table, f, ensure_ascii=False, indent=0, sort_keys=True)
            f.write('\n')
        print(f'{path}: {len(table)} texts')


def talk_texts():
    """Every text of the slides, votes and topics a phone can show."""
    res = os.path.join(ROOT, 'backend', 'src', 'main', 'resources')
    seen = []

    def add(x):
        if isinstance(x, str):
            x = normal(x)
            if x and any(c.isalpha() for c in x) and x not in seen:
                seen.append(x)
        elif isinstance(x, list):
            for y in x:
                add(y)
        elif isinstance(x, dict):
            for k, v in x.items():
                if k not in ('id', 'type', 'pollId', 'topics', 'highlight', 'shown', '$comment', 'source'):
                    add(v)
    for slide in json.load(open(os.path.join(res, 'deck.json')))['slides']:
        add(slide)
    add(json.load(open(os.path.join(res, 'polls.json'))))
    add(json.load(open(os.path.join(res, 'topics.json'))))
    return seen


if __name__ == '__main__':
    os.makedirs(OUT, exist_ok=True)
    write('talk', T)
    write('common', C)
    if '--check' in sys.argv:
        known = {normal(r[0]) for r in T} | {normal(r[0]) for r in C}
        missing = [t for t in talk_texts() if t not in known]
        print(f'{len(missing)} texts of the talk have no translation' + (':' if missing else '.'))
        for t in missing:
            print('  ' + t)
