#!/usr/bin/env python3
"""Bind Mozc caches to their inputs and verify downloaded outputs before installation."""

import argparse
import hashlib
import json
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[1]
LOCK = json.loads((ROOT / 'build-lock.json').read_bytes())
MOZC = LOCK['upstreams']['mozc']
LOCAL = MOZC['prebuilt']
ABIS = ('arm64-v8a', 'x86_64')
REQUIRED = {'mozc.data', 'host/kotomo_mozc_service', 'host/libkotomo_mozc.so', 'host/mozc.data',
            *(f'{abi}/libkotomo_mozc.so' for abi in ABIS)}
MANIFEST = 'bundle.json'


def digest(file):
    """Hash a non-empty regular file."""
    if file.is_symlink() or not file.is_file() or not file.stat().st_size:
        raise ValueError(f'invalid Mozc file {file.name}')
    with file.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def fingerprint():
    """Bind the archive to the engine, glue, patches, builder and toolchains."""
    gitlink = subprocess.check_output(['git', 'rev-parse', 'HEAD:third_party/mozc'], cwd=ROOT, text=True).strip()
    if gitlink != MOZC['commit']:
        raise ValueError('Mozc gitlink disagrees with build-lock.json')
    sources = {'source': MOZC['commit'], 'bazel': MOZC['bazel'], 'ndk': MOZC['ndk'],
               'bazelisk': LOCK['toolchain']['bazelisk'], 'jdk': LOCK['toolchain']['jdk'], 'abis': ABIS}
    names = subprocess.check_output(['git', 'ls-files', '-z', 'core/mozc', 'patches/mozc'], cwd=ROOT).decode().split('\0')
    names.extend(['scripts/build-mozc.sh', 'scripts/mozc_bundle.py'])
    sources['files'] = {name: hashlib.sha256((ROOT / name).read_bytes().replace(b'\r\n', b'\n')).hexdigest()
                        for name in names if name}
    return hashlib.sha256(json.dumps(sources, sort_keys=True).encode()).hexdigest()


def inventory(folder):
    """Require every host and Android output and reject injected files and links."""
    if folder.is_symlink() or not folder.is_dir():
        raise ValueError('missing or unsafe Mozc output directory')
    entries = list(folder.rglob('*'))
    if any(p.is_symlink() for p in entries):
        raise ValueError('unexpected symlink in Mozc bundle')
    files = {p.relative_to(folder).as_posix() for p in entries if p.is_file()} - {MANIFEST, 'SHA256SUMS'}
    if files != REQUIRED:
        raise ValueError(f'Mozc file set mismatch: {sorted(files ^ REQUIRED)}')
    return {key: digest(folder / key) for key in sorted(files)}


def seal(folder, host):
    """Record output hashes only after a successful compile and test."""
    manifest = {'format': 1, 'inputs': fingerprint(), 'host': host, 'sha256': inventory(folder)}
    (folder / MANIFEST).write_text(json.dumps(manifest, sort_keys=True) + '\n', encoding='utf-8')


def verify(folder, host=None, expected=None):
    """Check actual bytes against the manifest and, for CI artifacts, the producing job digest."""
    hashes = inventory(folder)
    file = folder / MANIFEST
    if expected and digest(file) != expected:
        raise ValueError('Mozc artifact manifest digest mismatch')
    record = json.loads(file.read_bytes())
    if record.get('format') != 1 or record.get('inputs') != fingerprint() or record.get('sha256') != hashes:
        raise ValueError('Mozc source or output mismatch')
    if not record.get('host') or (host and record['host'] != host):
        raise ValueError('Mozc build toolchain mismatch')
    return hashes


def install(folder, target):
    """Stage and verify all pinned Android files before replacing an existing managed installation."""
    if target.is_symlink() or (target.exists() and not target.is_dir()):
        raise ValueError('unsafe install destination')
    with tempfile.TemporaryDirectory(dir=target.parent, prefix='mozc-install-') as tmp:
        stage = Path(tmp) / 'new'
        previous = Path(tmp) / 'previous'
        for item, sha in LOCAL['sha256'].items():
            dest = stage / ('assets' if item == 'mozc.data' else 'jniLibs') / item
            dest.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(folder / item, dest)
            if digest(dest) != sha:
                raise ValueError(f'local pin mismatch for {item}')
        if target.exists():
            allowed = {p.relative_to(stage) for p in stage.rglob('*')}
            if any(p.is_symlink() or p.relative_to(target) not in allowed for p in target.rglob('*')):
                raise ValueError('unrecognized files in existing Mozc installation')
            target.rename(previous)
        try:
            stage.rename(target)
        except BaseException:
            if previous.exists():
                previous.rename(target)
            raise


def fetch():
    """Consider successful main pushes with matching source identity and local file pins only."""
    repo = LOCAL['repository']
    path = f'repos/{repo}/actions/workflows/build.yml/runs?branch=main&status=success&event=push&per_page=20'
    runs = json.loads(subprocess.check_output(['gh', 'api', path]))['workflow_runs']
    for run in runs:
        if (run['event'], run['head_branch'], run['conclusion'], run['repository']['full_name']) != ('push', 'main', 'success', repo):
            continue
        if run['path'] != '.github/workflows/build.yml' or (run.get('head_repository') or {}).get('full_name') != repo:
            continue
        name = f"kotomo-mozc-{run['id']}-{run['run_attempt']}"
        with tempfile.TemporaryDirectory(dir=ROOT / 'build', prefix='mozc-fetch-') as tmp:
            try:
                subprocess.run(['gh', 'run', 'download', str(run['id']), '-R', repo, '-n', name, '-D', tmp], check=True)
                hashes = verify(Path(tmp))
                if any(hashes[key] != wanted for key, wanted in LOCAL['sha256'].items()):
                    continue
                install(Path(tmp), ROOT / 'build/mozc-prebuilt')
                print(f'Installed verified {name}')
                return
            except (ValueError, FileNotFoundError, subprocess.CalledProcessError):
                continue
    raise ValueError('No matching Mozc bundle. Rebuild on x86_64 Linux or macOS with scripts/build-mozc.sh --abi arm64-v8a --abi x86_64')


def main():
    """Expose the same cache and artifact checks locally and in Actions."""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action', choices=['key', 'seal', 'verify', 'fetch'])
    parser.add_argument('--dir', type=Path, default=ROOT / 'build/mozc/out')
    parser.add_argument('--host')
    parser.add_argument('--digest')
    args = parser.parse_args()
    if args.action == 'key':
        print(fingerprint())
    elif args.action == 'fetch':
        (ROOT / 'build').mkdir(exist_ok=True)
        fetch()
    else:
        if args.action == 'seal':
            if not args.host:
                parser.error('seal requires --host')
            seal(args.dir, args.host)
        verify(args.dir, args.host, args.digest)
        print(digest(args.dir / MANIFEST))


if __name__ == '__main__':
    try:
        main()
    except (ValueError, OSError, subprocess.CalledProcessError) as error:
        sys.exit(f'mozc: {error}')
