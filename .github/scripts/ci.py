#!/usr/bin/env python3
"""Classify repository changes, check job outcomes and verify shared data artifacts."""

import argparse
import csv
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
DATA = ('rime-prebuilt', 'lexicon', 'emoji')
FULL = ('native', 'mozc', 'data', 'host', 'android')
DOCS = {'README', 'ai', 'backup', 'clipboard', 'decisions', 'development', 'dictionaries', 'engine-contract',
        'functions/INDEX', 'lexicon-format', 'platform-notes', 'settings-format', 'third-party', 'translation-guide',
        'upstream', 'user-guide'}
DOC_PATHS = {'README.md', 'AGENTS.md', 'PLAN.md', 'design/README.md'} | {
    f'doc/{lang}/{name}.md' for lang in ('en-us', 'zh-cn') for name in DOCS}


def sha(file):
    """Hash the exact bytes transmitted between jobs."""
    with file.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def output(**values):
    """Publish only validated single-line job outputs."""
    for key, value in values.items():
        text = f'{key}={value}'
        if '\r' in text or '\n' in text:
            raise ValueError('invalid output')
        print(text)
        if os.getenv('GITHUB_OUTPUT'):
            with open(os.environ['GITHUB_OUTPUT'], 'a', encoding='utf-8') as out:
                print(text, file=out)


def docs_only(paths):
    """Recognize positive Markdown allowlist matches. A missing diff always requires a build."""
    return bool(paths) and all(path in DOC_PATHS for path in paths)


def classify(event, payload):
    """Diff the PR merge base or push parent, treating renames as a deletion plus an addition."""
    if event == 'pull_request':
        pr = payload['pull_request']
        base, head = pr['base']['sha'], pr['head']['sha']
    elif event == 'push':
        base, head = payload.get('before'), payload.get('after')
    else:
        return 'full'
    if not all(re.fullmatch('[0-9a-f]{40}', rev or '') and int(rev, 16) for rev in (base, head)):
        return 'full'
    try:
        if event == 'pull_request':
            base = subprocess.check_output(['git', 'merge-base', base, head], text=True, cwd=ROOT).strip()
        names = subprocess.check_output(['git', 'diff', '--no-renames', '--name-only', '-z', base, head, '--'], cwd=ROOT)
        paths = names.decode().rstrip('\0').split('\0')
    except (subprocess.CalledProcessError, UnicodeError):
        return 'full'
    return 'docs' if docs_only(paths) else 'full'


def require_results(plan, jobs):
    """Fail the aggregate check on a skipped dependency, cancellation or zero real tests."""
    if plan not in ('docs', 'full'):
        raise ValueError('missing classification')
    for name in ('classify', 'docs', *FULL):
        want = 'skipped' if plan == 'docs' and name in FULL else 'success'
        if jobs.get(name, {}).get('result') != want:
            raise ValueError(f'{name}: expected {want}')
    if plan == 'full':
        for job, fields in {'native': ['tests'], 'host': ['cases', 'tests'], 'android': ['tests']}.items():
            for key in fields:
                if int(jobs[job]['outputs'].get(key) or 0) <= 0:
                    raise ValueError(f'{job}: no {key} executed')
        for name in ('mozc', 'data', 'android'):
            if not re.fullmatch('[a-f0-9]{64}', jobs[name]['outputs'].get('digest', '')):
                raise ValueError(f'{name}: missing verified manifest digest')


def count_tests(folder):
    """Count executed test cases from JUnit XML and reject failures and empty suites."""
    total = 0
    for report in folder.glob('TEST-*.xml'):
        suite = ET.parse(report).getroot()
        if int(suite.get('failures', '0')) or int(suite.get('errors', '0')):
            raise ValueError(f'JUnit failure: {report.name}')
        total += sum(case.find('skipped') is None for case in suite.findall('testcase'))
    if total <= 0:
        raise ValueError('No tests executed')
    return total


def data_records(folder):
    """Build the exact inventory of shared data. Reject missing mandatory outputs or symlinks."""
    records = {}
    for subdir in DATA:
        if (folder / subdir).is_symlink():
            raise ValueError(f'unexpected symlink: {subdir}')
        for path in sorted((folder / subdir).rglob('*')):
            if path.is_symlink():
                raise ValueError('unexpected symlink')
            if path.is_file() and not any(p.startswith('.') for p in path.relative_to(folder).parts):
                records[path.relative_to(folder).as_posix()] = sha(path)
    for name in ('rime-prebuilt/build/default.yaml', 'lexicon/cross.klx', 'lexicon/collocations.kcol',
                 'lexicon/english/main_en_us.dict', 'emoji/emoji.tsv', 'emoji/regional-hk.txt'):
        if name not in records or not (folder / name).stat().st_size:
            raise ValueError(f'missing {name}')
    return records


def validate_corpus(folder):
    """Require both conversion routes, every app row, and the summary-only evaluation reports."""
    with (ROOT / 'tests/conversion/corpus.tsv').open(encoding='utf-8') as source:
        expected = {row[0] for row in csv.reader(source, delimiter='\t') if row and row[0] != 'id' and not row[0].startswith('#')}
    with (folder / 'results.tsv').open(encoding='utf-8') as source:
        rows = list(csv.DictReader(source, delimiter='\t'))
    if not expected or {row['id'] for row in rows if row['status'] == 'PASS'} != expected or len(rows) != len(expected):
        raise ValueError('missing or failing application corpus cases')
    for report in ('report.txt', 'mixed-report.txt', 'calibration-report.txt', 'holdout-report.txt', 'replay-metrics.tsv', 'unseen-summary.tsv'):
        if not (folder / report).stat().st_size:
            raise ValueError(f'empty {report}')
    for file in ('report.txt', 'mixed-report.txt'):
        if not re.search(r'\b0 rank_slip\b', (folder / file).read_text(encoding='utf-8')):
            raise ValueError(f'missing rank comparison or slipped rank in {file}')
    match = re.search(r'Mixed lines through the coordinator: (\d+)/(\d+) pass', (folder / 'mixed-report.txt').read_text())
    if not match or match[1] != match[2] or int(match[1]) < 1:
        raise ValueError('incomplete mixed corpus')
    with (folder / 'replay-metrics.tsv').open(encoding='utf-8') as source:
        replay = list(csv.DictReader(source, delimiter='\t'))
    if not replay or any(int(row['keys']) < 1 or int(row['parity_misses']) for row in replay):
        raise ValueError('missing replay or incremental comparison failed')
    with (folder / 'unseen-summary.tsv').open(encoding='utf-8') as source:
        summary = list(csv.DictReader(source, delimiter='\t'))
    if ({row['mode'] for row in summary} != {'MIXED', 'CHINESE', 'ENGLISH', 'JAPANESE'} or
            any(int(row['n']) < 1 or row['n'] != row['pass'] for row in summary)):
        raise ValueError('independent evaluation missing or regressed')
    return len(rows)


def main():
    """Run the operation selected by the workflow without evaluating event text as shell code."""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('task', choices=['classify', 'result', 'data', 'verify', 'native', 'host', 'android'])
    args = parser.parse_args()
    build = ROOT / 'build'
    if args.task == 'classify':
        plan = classify(os.environ['GITHUB_EVENT_NAME'], json.loads(Path(os.environ['GITHUB_EVENT_PATH']).read_bytes()))
        tools = json.loads((ROOT / 'build-lock.json').read_bytes())['toolchain']
        output(plan=plan, **{key: tools[key] for key in ('jdk', 'compileSdk', 'buildTools', 'cmake', 'ndk')})
        print('Only approved documentation paths changed' if plan == 'docs' else 'Full build required')
    elif args.task == 'result':
        require_results(os.environ['PLAN'], json.loads(os.environ['JOBS']))
        print('Verified all required jobs for', os.environ['PLAN'])
    elif args.task in ('data', 'verify'):
        manifest = build / 'inputs.json'
        record = {'sha': os.environ['GITHUB_SHA'], 'lock': sha(ROOT / 'build-lock.json'), 'files': data_records(build)}
        if args.task == 'data':
            manifest.write_text(json.dumps(record, sort_keys=True) + '\n')
            output(digest=sha(manifest))
        elif sha(manifest) != os.environ['DATA_DIGEST'] or record != json.loads(manifest.read_bytes()):
            raise ValueError('downloaded build data has changed')
    elif args.task == 'native':
        logs = Path(os.environ['RUNNER_TEMP'])
        tests = len(ET.parse(logs / 'TEST-rime.xml').findall(".//testcase[@status='run']"))
        english = (logs / 'english.log').read_text()
        checks = len(re.findall('^PASS ', english, re.M))
        if not tests or not checks or 'english host test: PASS' not in english:
            raise ValueError('missing native tests')
        output(tests=tests + checks)
    else:
        counts = {'tests': count_tests(ROOT / 'app/build/test-results/testDebugUnitTest')}
        if args.task == 'host':
            counts['cases'] = validate_corpus(build / 'conversion')
        output(**counts)


if __name__ == '__main__':
    main()
