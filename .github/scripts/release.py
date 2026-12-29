#!/usr/bin/env python3
"""Prepare unsigned APKs, authenticate a main build and audit an annotated-tag release."""

import argparse
from datetime import datetime
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import time
import zipfile

from ci import ROOT, output, sha

REPO = 'YuanZhe-99/Kotomo'
BUILD = '.github/workflows/build.yml'
ABIS = ('arm64-v8a', 'x86_64')
OUT = ROOT / 'build/release'
LOCK = ROOT / 'build-lock.json'
TOOLS = json.loads(LOCK.read_bytes())['toolchain']
FILES = {f'{abi}.apk' for abi in ABIS} | {'mapping.txt'}
TAG = re.compile(r'v(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)')
HASH = re.compile('[a-f0-9]{64}')


def git(*args):
    """Read the checked-out tag, version file and main history."""
    return subprocess.check_output(['git', *args], cwd=ROOT, text=True).strip()


def version(text):
    """Read the single Android version declaration and reject ambiguous values."""
    names = re.findall(r'^\s*versionName = "([\d.]+)"\s*$', text, re.M)
    codes = re.findall(r'^\s*versionCode = (\d+)\s*$', text, re.M)
    if len(names) != 1 or len(codes) != 1 or not TAG.fullmatch('v' + names[0]) or int(codes[0]) < 1:
        raise ValueError('invalid Android version')
    return 'v' + names[0], int(codes[0])


def newer(current, previous):
    """Require a strictly increasing release tag and Android version code."""
    a, b = TAG.fullmatch(current[0]), TAG.fullmatch(previous[0])
    if not a or not b or tuple(map(int, a.groups())) <= tuple(map(int, b.groups())) or current[1] <= previous[1]:
        raise ValueError('release versions must increase')


def names(tag):
    """Return the two public filenames, preserving the existing naming convention."""
    if not TAG.fullmatch(tag):
        raise ValueError('invalid release tag')
    return {abi: f'Kotomo-{tag}-{abi}.apk' for abi in ABIS}


def notes(tag):
    """Extract one complete version entry per language and link to the matching source tag."""
    sections = []
    for lang, heading in [('en-us', 'English'), ('zh-cn', '简体中文')]:
        history = (ROOT / 'doc' / lang / 'version-history.md').read_text(encoding='utf-8')
        entries = re.split(r'^## ', history, flags=re.M)[1:]
        matches = [entry for entry in entries if entry.startswith(tag[1:] + ' (')]
        if len(matches) != 1 or matches[0] != entries[0] or '\n- ' not in matches[0]:
            raise ValueError(f'missing or stale {lang} release notes for {tag}')
        body = matches[0].split('\n', 1)[1].strip()
        body = re.sub(r'\]\(([\w-]+\.md(?:#[\w-]+)?)\)',
                      rf'](https://github.com/{REPO}/blob/{tag}/doc/{lang}/\1)', body)
        sections.append(f'## {heading}\n\n{body}')
    return '\n\n'.join(sections)


def sdk(name, *args, check=True):
    """Invoke the build-tools revision selected for this checkout."""
    tool = Path(os.environ['ANDROID_HOME']) / 'build-tools' / TOOLS['buildTools'] / name
    return subprocess.run([tool, *args], capture_output=True, check=check, text=True, encoding='utf-8', errors='replace')


def certificate(path):
    """Require one verified signer, returning its public certificate digest."""
    result = sdk('apksigner', 'verify', '--print-certs', path)
    certs = re.findall(r'certificate SHA-256 digest: ([0-9a-f]{64})', result.stdout)
    if len(set(certs)) != 1:
        raise ValueError('missing or ambiguous signing identity')
    return certs[0]


def check_entries(apk, abi):
    """Inspect every required native library, mmap dictionary, data file and bundled notice."""
    if len(apk.namelist()) != len(set(apk.namelist())) or apk.testzip():
        raise ValueError('invalid APK ZIP entries')
    entries = {f.filename for f in apk.infolist() if f.file_size}
    if {name.split('/')[1] for name in entries if name.startswith('lib/')} != {abi}:
        raise ValueError('wrong ABI')
    libraries = {f'lib/{abi}/libkotomo_{lib}.so' for lib in ('core', 'mozc', 'rime', 'english')}
    mapped = {'assets/' + name for name in ('cross.klx', 'collocations.kcol', 'main_en_us.dict', 'jp_dict.kdic')}
    mapped.update(f'assets/study-{a}-{b}.kdic' for a in ('en', 'zh', 'ja') for b in ('en', 'zh', 'ja') if a != b)
    expected = libraries | mapped | {'assets/mozc.data', 'assets/emoji.tsv', 'assets/regional-hk.txt', 'classes.dex'}
    if expected - entries:
        raise ValueError(f'missing APK entries {sorted(expected - entries)}')
    if any(apk.getinfo(name).compress_type != zipfile.ZIP_STORED for name in mapped):
        raise ValueError('compressed mmap data')
    notices = ROOT / 'app/src/main/assets/notices'
    required = {'apache-2.0.txt', 'commons-compress.txt', 'commons-io.txt', 'scowl.txt', 'sudachi.txt', 'zstd-jni.txt', 'zstd.txt'}
    if not required <= {p.name for p in notices.glob('*.txt')}:
        raise ValueError('missing source notices')
    for file in notices.glob('*.txt'):
        name = 'assets/notices/' + file.name
        if name not in entries or apk.read(name) != file.read_bytes():
            raise ValueError(f'missing or incorrect notice {file.name}')


def check_apk(path, abi, current, signer=None):
    """Validate release identity, alignment, packaged resources and signature state."""
    sdk('zipalign', '-c', '-P', '16', '4', path)
    badging = sdk('aapt2', 'dump', 'badging', path).stdout
    package = re.search(r"^package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", badging, re.M)
    if (not package or package.groups() != ('com.yuanzhe.kotomo', str(current[1]), current[0][1:]) or
            'application-debuggable' in badging or f"native-code: '{abi}'" not in badging):
        raise ValueError('wrong application, version, ABI or debug flag')
    with zipfile.ZipFile(path) as apk:
        check_entries(apk, abi)
    if signer:
        if certificate(path) != signer:
            raise ValueError('release signing identity changed')
    else:
        result = sdk('apksigner', 'verify', path, check=False)
        if result.returncode != 1 or 'DOES NOT VERIFY' not in result.stderr + result.stdout:
            raise ValueError('expected an unsigned APK')


def identity(commit, run, attempt, current):
    """Bind release outputs to the exact source, lock, workflow and run attempt."""
    inputs = ['build-lock.json', 'gradle/libs.versions.toml', 'gradle/wrapper/gradle-wrapper.properties',
              'app/build.gradle.kts', BUILD, '.github/workflows/mozc.yml']
    return {'format': 1, 'commit': commit, 'run': int(run), 'attempt': int(attempt), 'workflow': BUILD,
            'version': current[0], 'code': current[1], 'abis': list(ABIS), 'tools': TOOLS,
            'sources': {name: sha(ROOT / name) for name in inputs}}


def records(folder):
    """Hash exactly the two APKs and R8 mapping, rejecting links and empty outputs."""
    if folder.is_symlink() or {f.name for f in folder.iterdir()} - {'manifest.json'} != FILES:
        raise ValueError('unexpected release artifact contents')
    if any(f.is_symlink() or not f.is_file() or not f.stat().st_size for f in folder.iterdir()):
        raise ValueError('empty or unsafe artifact')
    return {name: {'sha256': sha(folder / name), 'size': (folder / name).stat().st_size} for name in sorted(FILES)}


def verify(folder, expected, current):
    """Check a received manifest against verified run metadata and recomputed output bytes."""
    hashes = records(folder)
    manifest = json.loads((folder / 'manifest.json').read_bytes())
    if not isinstance(manifest, dict) or manifest != dict(expected, files=hashes, inputs=manifest.get('inputs')):
        raise ValueError('release manifest differs from authenticated run or files')
    if (not isinstance(manifest['inputs'], dict) or set(manifest['inputs']) != {'mozc', 'data', 'dependencies'} or
            not all(isinstance(v, str) and HASH.fullmatch(v) for v in manifest['inputs'].values())):
        raise ValueError('missing input digest')
    for abi in ABIS:
        check_apk(folder / f'{abi}.apk', abi, current)
    return hashes


def prepare(current, commit):
    """Create the immutable CI artifact or a local preview from real unsigned Gradle outputs."""
    build = ROOT / 'app/build/outputs'
    dest = OUT / 'unsigned'
    dest.mkdir(parents=True, exist_ok=True)
    expected = identity(commit, os.getenv('GITHUB_RUN_ID', 0), os.getenv('GITHUB_RUN_ATTEMPT', 0), current)
    inputs = {'mozc': os.getenv('MOZC_DIGEST'), 'data': os.getenv('DATA_DIGEST'), 'dependencies': os.getenv('GRAPH_DIGEST')}
    if not os.getenv('GITHUB_ACTIONS'):
        graph = ROOT / 'build/release-graph.txt'
        inputs = {'mozc': sha(ROOT / 'build/mozc-prebuilt/assets/mozc.data'),
                  'data': sha(ROOT / 'build/lexicon/cross.klx'), 'dependencies': sha(graph if graph.is_file() else ROOT / 'gradle/libs.versions.toml')}
    for abi in ABIS:
        shutil.copyfile(build / f'apk/release/app-{abi}-release-unsigned.apk', dest / f'{abi}.apk')
    shutil.copyfile(build / 'mapping/release/mapping.txt', dest / 'mapping.txt')
    manifest = dest / 'manifest.json'
    manifest.write_text(json.dumps(dict(expected, inputs=inputs, files=records(dest)), sort_keys=True) + '\n')
    verify(dest, expected, current)
    output(digest=sha(manifest))


def gh(*args, **kwargs):
    """Run GitHub CLI with arguments only, stopping on any failed read or write."""
    return subprocess.run(['gh', *args], cwd=ROOT, check=True, **kwargs)


def api(path, *args):
    """Read one GitHub API resource for the official repository."""
    return json.loads(gh('api', f'repos/{REPO}/{path}', *args, stdout=subprocess.PIPE).stdout)


def guard(current, commit):
    """Require a trusted annotated tag on main and check the previous public release."""
    tag = current[0]
    if (os.getenv('GITHUB_REPOSITORY'), os.getenv('GITHUB_EVENT_NAME'), os.getenv('GITHUB_REF')) != (REPO, 'push', 'refs/tags/' + tag):
        raise ValueError('only a version tag push in the official repository may release')
    ref = api('git/ref/tags/' + tag)['object']
    if ref['type'] != 'tag' or git('rev-parse', 'refs/tags/' + tag) != ref['sha']:
        raise ValueError('expected the original annotated tag')
    obj = api('git/tags/' + ref['sha'])
    if obj['tag'] != tag or obj['object']['type'] != 'commit' or obj['object']['sha'] != commit or commit != git('rev-parse', 'HEAD'):
        raise ValueError('tag commit mismatch')
    if api(f'compare/{commit}...main')['status'] not in ('ahead', 'identical'):
        raise ValueError('tagged commit is outside main')
    latest = api('releases/latest')
    previous = latest['tag_name']
    if not TAG.fullmatch(previous) or latest['draft'] or latest['prerelease']:
        raise ValueError('missing official predecessor')
    old = version(git('show', f'{previous}:app/build.gradle.kts'))
    if old[0] != previous:
        raise ValueError('previous version mismatch')
    newer(current, old)
    notes(tag)
    return latest


def select_run(runs, commit):
    """Choose the newest push, even when it is still pending or failed. Never fall back."""
    eligible = [r for r in runs if r['repository']['full_name'] == REPO and (r.get('head_repository') or {}).get('full_name') == REPO
                and r['event'] == 'push' and r['path'] == BUILD and r['head_branch'] == 'main' and r['head_sha'] == commit]
    return max(eligible, key=lambda r: (r['run_number'], r['run_attempt']), default=None)


def check_jobs(run, jobs):
    """Reject docs-only builds, previous attempts and skipped or cancelled jobs."""
    required = {'classify', 'docs', 'data', 'native', 'mozc / mozc', 'android', 'host', 'Result'}
    completed = {j['name'] for j in jobs if j['conclusion'] == 'success' and j['run_id'] == run['id']
                 and j['run_attempt'] == run['run_attempt'] and j['head_sha'] == run['head_sha']}
    if run['conclusion'] != 'success' or required - completed:
        raise ValueError(f'incomplete main build {sorted(required - completed)}')


def authenticate(commit, *, allow_rerun=True):
    """Wait for an early tag, allowing one full rerun when its artifact expired."""
    deadline = time.monotonic() + 160 * 60
    rerun = None
    while time.monotonic() < deadline:
        data = api(f'actions/workflows/build.yml/runs?branch=main&event=push&head_sha={commit}')
        run = select_run(data['workflow_runs'], commit)
        if not run or run['status'] != 'completed' or (run['id'], run['run_attempt']) == rerun:
            if not allow_rerun:
                raise ValueError('main build is no longer current')
            time.sleep(30)
            continue
        rid, attempt = run['id'], run['run_attempt']
        jobs = api(f'actions/runs/{rid}/attempts/{attempt}/jobs?per_page=100')['jobs']
        check_jobs(run, jobs)
        name = f'kotomo-release-{rid}-{attempt}'
        found = [a for a in api(f'actions/runs/{rid}/artifacts?per_page=100&name={name}')['artifacts'] if a['name'] == name]
        if not found or (len(found) == 1 and found[0]['expired']):
            if not allow_rerun or rerun or (not found and time.time() - datetime.fromisoformat(run['updated_at']).timestamp() < 30 * 86400):
                raise ValueError('required build artifact unavailable')
            gh('api', '-X', 'POST', f'repos/{REPO}/actions/runs/{rid}/rerun')
            rerun = rid, attempt
            continue
        if (len(found) != 1 or not re.fullmatch('sha256:[0-9a-f]{64}', found[0].get('digest') or '') or
                found[0]['workflow_run']['id'] != rid or found[0]['workflow_run']['head_sha'] != commit):
            raise ValueError('ambiguous or unverified artifact')
        return run, found[0]
    raise ValueError('timed out waiting for the matching main build')


def extract(archive, artifact, dest):
    """Check the service digest and extract just the four expected regular files."""
    if 'sha256:' + sha(archive) != artifact['digest']:
        raise ValueError('artifact archive digest mismatch')
    with zipfile.ZipFile(archive) as bundle:
        if sorted(bundle.namelist()) != sorted(FILES | {'manifest.json'}):
            raise ValueError('invalid artifact file set')
        dest.mkdir(parents=True, exist_ok=False)
        for name in bundle.namelist():
            with bundle.open(name) as source, (dest / name).open('xb') as target:
                shutil.copyfileobj(source, target)


def collect(current, commit):
    """Download one authenticated unsigned archive and expose only its APKs to signing."""
    guard(current, commit)
    run, artifact = authenticate(commit)
    with tempfile.TemporaryDirectory() as tmp:
        archive = Path(tmp) / 'bundle.zip'
        with archive.open('wb') as file:
            gh('api', f"repos/{REPO}/actions/artifacts/{artifact['id']}/zip", stdout=file)
        folder = OUT / 'unsigned'
        extract(archive, artifact, folder)
    expected = identity(commit, run['id'], run['run_attempt'], current)
    hashes = verify(folder, expected, current)
    guard(current, commit)
    if not re.fullmatch(r'\d+\.\d+\.\d+', TOOLS['buildTools']):
        raise ValueError('invalid signing tool version')
    output(arm=hashes['arm64-v8a.apk']['sha256'], x86=hashes['x86_64.apk']['sha256'], tools=TOOLS['buildTools'],
           run=run['id'], attempt=run['run_attempt'])


def download(asset, path):
    """Read the actual uploaded bytes and compare both length and SHA-256."""
    with path.open('wb') as file:
        gh('api', '-H', 'Accept: application/octet-stream', f"repos/{REPO}/releases/assets/{asset['id']}", stdout=file)
    if path.stat().st_size != asset['size'] or 'sha256:' + sha(path) != asset['digest']:
        raise ValueError('uploaded bytes differ from release metadata')


def audit(release, tag, wanted, draft, partial=False):
    """Allow resuming only an identical draft and never overwrite an existing asset."""
    if (release['tag_name'] != tag or release['name'] != 'Kotomo ' + tag or release['prerelease'] or
            release['draft'] != draft or release['body'].replace('\r\n', '\n').strip() != notes(tag)):
        raise ValueError('conflicting release metadata')
    seen = set()
    for asset in release['assets']:
        name = asset['name']
        if (name in seen or name not in wanted or asset['state'] != 'uploaded' or
                (asset['size'], asset.get('digest')) != wanted[name]):
            raise ValueError('conflicting release assets')
        seen.add(name)
    if not partial and seen != wanted.keys():
        raise ValueError('missing release assets')
    return wanted.keys() - seen


def check_main(commit):
    """Refuse to publish after a superseding build or attempt, without requesting another build."""
    run, _ = authenticate(commit, allow_rerun=False)
    if (str(run['id']), str(run['run_attempt'])) != (os.environ['MAIN_RUN'], os.environ['MAIN_ATTEMPT']):
        raise ValueError('build superseded during signing')


def publish(current, commit):
    """Validate both signed APKs, finish a matching draft, then verify both public downloads."""
    previous = guard(current, commit)
    check_main(commit)
    tag = current[0]
    old_name = names(previous['tag_name'])['arm64-v8a']
    with tempfile.TemporaryDirectory() as tmp:
        path = Path(tmp) / old_name
        download(next(a for a in previous['assets'] if a['name'] == old_name), path)
        signer = certificate(path)
    wanted = {}
    signed = OUT / 'signed'
    if {file.name for file in signed.iterdir()} != set(names(tag).values()):
        raise ValueError('unexpected signed artifact contents')
    for abi, filename in names(tag).items():
        path = OUT / 'signed' / filename
        if path.is_symlink() or not path.is_file():
            raise ValueError('invalid signed artifact')
        check_apk(path, abi, current, signer)
        wanted[filename] = path.stat().st_size, 'sha256:' + sha(path)
    existing = [item for item in api('releases?per_page=100') if item['tag_name'] == tag]
    if len(existing) > 1:
        raise ValueError('ambiguous release')
    if existing:
        draft = existing[0]
    else:
        draft = api('releases', '-X', 'POST', '-f', 'tag_name=' + tag, '-f', 'target_commitish=' + commit,
                    '-f', 'name=Kotomo ' + tag, '-f', 'body=' + notes(tag), '-F', 'draft=true')
    rid = draft['id']
    if draft['target_commitish'] != commit:
        raise ValueError('conflicting release target')
    for missing in sorted(audit(draft, tag, wanted, True, partial=True)):
        gh('release', 'upload', tag, OUT / 'signed' / missing, '-R', REPO)
    for is_draft in (True, False):
        release = api(f'releases/{rid}')
        audit(release, tag, wanted, is_draft)
        with tempfile.TemporaryDirectory() as tmp:
            for asset in release['assets']:
                download(asset, Path(tmp) / asset['name'])
        if is_draft:
            if guard(current, commit)['id'] != previous['id']:
                raise ValueError('latest release changed')
            check_main(commit)
            api(f'releases/{rid}', '-X', 'PATCH', '-F', 'draft=false', '-f', 'make_latest=true')
    if api('releases/latest')['id'] != rid:
        raise ValueError('published release is not latest')


def main():
    """Keep preview and package checks independent of all GitHub credentials."""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action', choices=['preview', 'prepare', 'collect', 'publish'])
    action = parser.parse_args().action
    current = version((ROOT / 'app/build.gradle.kts').read_text(encoding='utf-8'))
    commit = git('rev-parse', 'HEAD')
    if action == 'preview':
        tag = current[0]
        print(f'# Kotomo {tag}\n\n' + notes(tag) + '\n')
        for filename in names(tag).values():
            print(f'- `{filename}`')
        print('\nChecks include application version, alignment, ABI, libraries, dictionaries, notices, signer and both download digests.')
    else:
        {'prepare': prepare, 'collect': collect, 'publish': publish}[action](current, commit)


if __name__ == '__main__':
    main()
