#!/usr/bin/env python3
"""Discover stable releases, preview selected updates and verify Kotomo's build inputs offline."""

import argparse
import concurrent.futures
import difflib
import email.utils
import functools
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import tomllib
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
LOCK = ROOT / 'build-lock.json'
CATALOG = ROOT / 'gradle/libs.versions.toml'
WRAPPER = ROOT / 'gradle/wrapper/gradle-wrapper.properties'
MIRRORS = {'agp': 'androidGradlePlugin', 'kotlin': 'kotlin', 'composeBom': 'composeBom'}
CODECS = {'commonsIo': 'commons-io', 'compress': 'commons-compress', 'zstd': 'zstd-jni'}
STABLE = re.compile(r'\d+(?:\.\d+)+(?:-\d+)?$')
RELEASES = {'boost': 'boostorg/boost', 'bazelisk': 'bazelbuild/bazelisk', 'jmdict-eng': 'scriptin/jmdict-simplified',
            'cldr-annotations': 'unicode-org/cldr-json', 'zhwiki': 'felixonmars/fcitx5-pinyin-zhwiki',
            'rime-frost': 'gaboolic/rime-frost', 'scowl': 'en-wl/wordlist', 'sudachidict': 'WorksApplications/SudachiDict',
            'noto-emoji': 'googlefonts/noto-emoji', 'twemoji': 'jdecked/twemoji', 'tomoshi': 'tomoshi-app/tomoshi-dict-data'}
HEADS = {'thuocl': 'thunlp/THUOCL', 'neologd': 'neologd/mecab-ipadic-neologd', 'kanjium': 'mifunetoshiro/kanjium'}


def digest(path):
    """Stream a file without loading the dictionary or archive into memory."""
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def git(*args, cwd=ROOT):
    """Read local Git metadata without contacting a remote."""
    return subprocess.check_output(['git', *args], cwd=cwd, text=True, stderr=subprocess.DEVNULL).strip()


def fetch(url):
    """Read a publisher's metadata, forwarding GitHub authentication only to its API."""
    headers = {'User-Agent': 'Kotomo-source-check'}
    if url.startswith('https://api.github.com/') and os.getenv('GH_TOKEN'):
        headers['Authorization'] = 'Bearer ' + os.environ['GH_TOKEN']
    with urllib.request.urlopen(urllib.request.Request(url, headers=headers), timeout=30) as response:
        return response.read()


def version_key(value):
    """Compare stable numeric versions, including numeric Maven packaging revisions."""
    if not STABLE.fullmatch(value):
        raise ValueError(f'not a stable version: {value}')
    return tuple(map(int, re.split('[.-]', value)))


def maven_modules(catalog):
    """Group modules that must resolve to one common stable version. Compose uses its BOM."""
    result = {'agp': ['com.android.tools.build:gradle'], 'kotlin': ['org.jetbrains.kotlin:kotlin-gradle-plugin']}
    for lib in catalog['libraries'].values():
        if 'version' in lib:
            result.setdefault(lib['version']['ref'], []).append(lib['module'])
        elif not lib['module'].startswith('androidx.compose.'):
            raise ValueError(f'Unexpected unmanaged dependency {lib["module"]}')
    return result


def maven_versions(module):
    """Return stable versions for one artifact, excluding snapshots and previews."""
    group, artifact = module.split(':')
    google = group.startswith(('androidx.', 'com.android.', 'com.google.mlkit'))
    base = 'https://dl.google.com/dl/android/maven2' if google else 'https://repo.maven.apache.org/maven2'
    xml = ET.fromstring(fetch(f'{base}/{group.replace(".", "/")}/{artifact}/maven-metadata.xml'))
    return {item.text for item in xml.findall('./versioning/versions/version') if STABLE.fullmatch(item.text or '')}


def common_release(modules):
    """Find a shared stable version across all artifacts using the same catalog alias."""
    common = set.intersection(*(maven_versions(module) for module in modules))
    return max(common, key=version_key) if common else None


@functools.lru_cache(maxsize=1)
def sdk_versions():
    """Read Android's stable channel and discard extension SDKs and preview packages."""
    repo = ET.fromstring(fetch('https://dl.google.com/android/repository/repository2-3.xml'))
    found = {}
    for node in repo.findall('remotePackage'):
        ref = node.find('channelRef')
        if ref is None or ref.get('ref') != 'channel-0' or node.find('revision/preview') is not None:
            continue
        for key, prefix in [('compileSdk', 'platforms;android-'), ('buildTools', 'build-tools;'), ('cmake', 'cmake;'), ('ndk', 'ndk;')]:
            path = node.get('path', '')
            value = path.removeprefix(prefix)
            if path.startswith(prefix) and re.fullmatch(r'\d+(\.\d+)*', value):
                found.setdefault(key, []).append(value)
    return {k: max(v, key=lambda s: tuple(map(int, s.split('.')))) for k, v in found.items()}


def github(project, endpoint):
    """Read metadata from one public source repository."""
    return json.loads(fetch(f'https://api.github.com/repos/{project}/{endpoint}'))


def last_modified(url):
    """Read the rolling extract's date without downloading a dictionary during discovery."""
    with urllib.request.urlopen(urllib.request.Request(url, method='HEAD'), timeout=30) as response:
        stamp = response.headers.get('Last-Modified')
        if not stamp:
            raise ValueError('missing upstream file timestamp')
        return email.utils.parsedate_to_datetime(stamp).date().isoformat()


def wanxiang_digest():
    """Compare the actual nightly asset digest because the publisher reuses the same tag."""
    assets = github('amzxyz/RIME-LMDG', 'releases/latest')['assets']
    checksum = next(a['digest'] for a in assets if a['name'] == 'dicts.zip')
    if not re.fullmatch('sha256:[a-f0-9]{64}', checksum or ''):
        raise ValueError('missing Wanxiang archive digest')
    return checksum[7:]


def current_sources(lock, catalog):
    """Return the current versions and independent, read-only probes for the lock inventory."""
    tools, upstreams, data = (lock[k] for k in ('toolchain', 'upstreams', 'dataSources'))
    checks = {k: (catalog['versions'][k], functools.partial(common_release, modules))
              for k, modules in maven_modules(catalog).items()}
    checks['gradle'] = (tools['gradle']['version'], lambda: json.loads(fetch('https://services.gradle.org/versions/current'))['version'])
    for name in ('compileSdk', 'buildTools', 'cmake', 'ndk'):
        checks[name] = (tools[name], lambda n=name: sdk_versions()[n])
    for name, pin in upstreams.items():
        if 'tag' not in pin:
            continue
        repo = pin['url'].removeprefix('https://github.com/').removesuffix('.git')
        checks[name] = (pin['tag'], lambda r=repo: github(r, 'releases/latest')['tag_name'])
    for name, repo in RELEASES.items():
        pin = tools.get(name, upstreams.get(name, data.get(name, {})))
        current = pin.get('version', lock['monitored'][name] if name in lock['monitored'] else '')
        checks[name] = (current, lambda r=repo: github(r, 'releases/latest')['tag_name'])
    for name, project, prefix in [('mozc', 'google/mozc', r'^\d+\.\d+\.\d+$'), ('rime-ice', 'iDvel/rime-ice', r'^20\d\d\.\d\d\.\d\d$')]:
        version = upstreams['mozc']['tag'] if name == 'mozc' else data[name]['version']
        checks[name] = (version, lambda r=project, p=prefix: next(t['name'] for t in github(r, 'tags?per_page=100') if re.fullmatch(p, t['name'])))
    heads = dict(HEADS)
    for name in ('rime-luna-pinyin', 'rime-prelude', 'rime-essay', 'rime-stroke'):
        heads[name] = data[name]['url'].removeprefix('https://github.com/')
    for name in data['mozcdic-ut']['commits']:
        heads[name] = 'utuhiro78/' + name
    for name, repo in heads.items():
        current = data.get(name, {}).get('commit') or data['mozcdic-ut']['commits'].get(name) or lock['monitored'][name]
        checks[name] = (current, lambda r=repo: github(r, 'commits/HEAD')['sha'])
    checks['latinime-dicttool'] = (upstreams['latinime-dicttool']['commit'], lambda: json.loads(
        fetch(upstreams['latinime-dicttool']['url'] + '/+/HEAD?format=JSON').split(b'\n', 1)[1])['commit'])
    for name in ('cc-cedict', 'english-wordlist'):
        url = re.sub(r'/commit/[a-f0-9]{40}/', '/branch/main/', data[name]['url'])
        checks[name] = (data[name]['sha256'], lambda url=url: hashlib.sha256(fetch(url)).hexdigest())
    checks['wanxiang'] = (data['catalog']['sha256']['dicts.zip'], wanxiang_digest)
    extract = data['wiktextract']
    for path in extract['sha256']:
        checks['wiktextract-' + path.split('/')[0]] = (extract['version'], functools.partial(last_modified, extract['base'] + path))
    checks['unihan'] = (data['unihan']['version'], lambda: re.search(r'version (\d+\.\d+\.\d+)',
        fetch('https://www.unicode.org/Public/UCD/latest/ReadMe.txt').decode()).group(1))
    checks['unicode-emoji'] = (data['unicode-emoji']['version'].split()[0], lambda: re.search(r'# Version: ([0-9.]+)',
        fetch('https://www.unicode.org/Public/emoji/latest/emoji-test.txt').decode()).group(1))
    return checks


def inspect_source(item):
    """Distinguish a changed version, deliberate preview, and an inaccessible publisher."""
    name, (current, probe) = item
    try:
        candidate = probe()
        if not candidate:
            if name != 'mlkitGenai':
                raise ValueError('no common stable version')
            return name, current, 'no stable version', 'preview required by both GenAI APIs'
        same = candidate == current or candidate.removeprefix('v').removeprefix('boost-') in current.split()
        status = 'unchanged' if same else 'review'
        if not same and name in ('compileSdk', 'ndk', 'cmake', 'agp', 'kotlin', 'gradle', 'buildTools'):
            status = 'compatibility review'
        return name, current, candidate, status
    except (OSError, ValueError, AttributeError, KeyError, StopIteration, ET.ParseError) as error:
        return name, current, '-', f'unavailable ({type(error).__name__})'


def cached_inputs(lock, include_packs):
    """Yield local files for the generators and optionally the converted downloadable catalog."""
    data = lock['dataSources']
    for name, pin in data.items():
        if name in ('rime-frost', 'neologd') or 'sha256' not in pin:
            continue
        if name in ('catalog', 'wiktextract', 'mozcdic-ut', 'scowl', 'thuocl', 'sudachidict', 'zhwiki') and not include_packs:
            continue
        folder = {'mozc-dictionary-oss': 'mozc', 'opencc-jpshinjitai': 'opencc', 'cldr-annotations': 'cldr',
                  'jmdict-eng': 'jmdict', 'mozcdic-ut': 'catalog', 'sudachidict': 'catalog', 'scowl': 'catalog'}.get(name, name)
        hashes = pin['sha256']
        if isinstance(hashes, str):
            path = Path(urllib.parse.unquote(urllib.parse.urlsplit(pin['url']).path)).name
            if name == 'english-wordlist':
                folder = 'aosp-dictionaries-' + pin['url'].split('/commit/')[1][:12]
            if name in ('jsr305', 'junit'):
                folder = Path(path).stem
            hashes = {path: hashes}
        for key, checksum in hashes.items():
            filename = Path(key).name
            if name == 'cldr-annotations':
                parts = key.split('/')
                filename = f'{parts[1]}-{parts[2]}.json'
            if name == 'rime-ice' and filename not in ('8105.dict.yaml', 'base.dict.yaml', 'ext.dict.yaml') and not include_packs:
                continue
            if name in ('thuocl', 'rime-ice') and filename == 'LICENSE':
                continue
            if name == 'scowl':
                filename = 'scowl.tar.gz'
            local = ROOT / '.deps' / folder / filename
            if name == 'zhwiki' and not local.exists():
                local = ROOT / '.deps/catalog' / filename
            yield name, local, checksum
    boost = lock['upstreams']['boost']
    yield 'boost', ROOT / '.deps/boost' / Path(boost['url']).name, boost['sha256']


def verify(lock, catalog, include_packs=True):
    """Fail closed if a toolchain mirror, Git tree, local file or recorded SHA differs."""
    errors = []
    tools, versions = lock['toolchain'], catalog['versions']
    for alias, key in MIRRORS.items():
        if versions[alias] != tools[key]:
            errors.append(f'{alias}: catalog and build-lock disagree')
    for alias, key in CODECS.items():
        if versions[alias] != lock['upstreams'][key]['version']:
            errors.append(f'{alias}: codec pins disagree')
    for name, value in versions.items():
        if not STABLE.fullmatch(value) and (name, value) != ('mlkitGenai', '1.0.0-beta1'):
            errors.append(f'{name}: unexpected preview or dynamic version {value}')
    gradle = tools['gradle']
    wrapper = dict(line.split('=', 1) for line in WRAPPER.read_text().splitlines() if '=' in line)
    if (wrapper.get('distributionUrl', '').replace('\\:', ':') != gradle['distribution'] or
            wrapper.get('distributionSha256Sum') != gradle['sha256'] or not re.fullmatch('[a-f0-9]{64}', gradle['sha256']) or
            not gradle['distribution'].endswith(f"/gradle-{gradle['version']}-bin.zip")):
        errors.append('gradle: wrapper URL or digest mismatch')
    if not tools['minSdk'] <= tools['targetSdk'] <= int(tools['compileSdk'].split('.')[0]):
        errors.append('Android platform levels are incompatible')
    modules = git('ls-files', '--stage', 'third_party').splitlines()
    if not any(row.startswith('160000 ') for row in modules):
        errors.append('missing submodule entries')
    for row in modules:
        if not row.startswith('160000 '):
            continue
        _, sha, _, path = row.split(maxsplit=3)
        name = Path(path).name
        pin = lock['upstreams'].get(name, lock['dataSources'].get(name, {}))
        if sha != pin.get('commit'):
            errors.append(f'{name}: unexpected submodule revision')
        if (ROOT / path / '.git').exists() and git('rev-parse', 'HEAD', cwd=ROOT / path) != sha:
            errors.append(f'{name}: checkout differs from gitlink')
    count = 0
    for name, path, expected in cached_inputs(lock, include_packs):
        if not path.is_file() or path.is_symlink() or digest(path) != expected:
            errors.append(f'{name}: missing or corrupt .deps/{path.parent.name}/{path.name}')
        count += 1
    latin = ROOT / '.deps/aosp-latinime'
    if not (latin / '.git').exists() or git('rev-parse', 'HEAD', cwd=latin) != lock['upstreams']['latinime-dicttool']['commit']:
        errors.append('latinime-dicttool: missing or incorrect Git revision')
    if errors:
        raise ValueError('\n'.join(errors))
    print(f'Verified {count} cached files, {len(versions)} version aliases, Git inputs and Gradle wrapper offline')


def update_files(name, old, new, catalog):
    """Prepare a reviewable edit of one version and its derived tables, leaving policy levels alone."""
    tool = name in ('ndk', 'cmake', 'buildTools', 'gradle')
    if (not tool and name not in catalog['versions']) or name in CODECS:
        raise ValueError('This input requires a reviewed archive digest, Git revision, licence or platform change')
    if not STABLE.fullmatch(new) or (STABLE.fullmatch(old) and version_key(new) < version_key(old)):
        raise ValueError('Expected a non-decreasing stable release')
    if old == new:
        return {}
    changes = {}
    def replace(path, expression, replacement):
        """Change precisely the field selected by the caller and never reformat unrelated lines."""
        text, n = re.subn(expression, replacement, changes.get(path, path.read_text(encoding='utf-8')), flags=re.M)
        if n != 1:
            raise ValueError(f'{name}: ambiguous or missing field in {path.name}')
        changes[path] = text
    if name == 'gradle':
        pin = json.loads(LOCK.read_bytes())['toolchain']['gradle']
        url = f'https://services.gradle.org/distributions/gradle-{new}-bin.zip'
        checksum = fetch(url + '.sha256').decode().strip()
        if not re.fullmatch('[a-f0-9]{64}', checksum):
            raise ValueError('invalid Gradle distribution digest')
        replace(LOCK, rf'("gradle": \{{\s+"version": "){re.escape(old)}"', rf'\g<1>{new}"')
        replace(LOCK, re.escape(pin['distribution']), url)
        replace(LOCK, re.escape(pin['sha256']), checksum)
        replace(WRAPPER, r'^distributionSha256Sum=' + re.escape(pin['sha256']) + '$', 'distributionSha256Sum=' + checksum)
        replace(WRAPPER, rf'gradle-{re.escape(old)}-bin\.zip$', f'gradle-{new}-bin.zip')
    elif tool:
        replace(LOCK, rf'"{name}": "{re.escape(old)}"', f'"{name}": "{new}"')
    else:
        replace(CATALOG, rf'^{re.escape(name)} = "{re.escape(old)}"$', f'{name} = "{new}"')
    if tool:
        for lang in ('en-us', 'zh-cn'):
            replace(ROOT / 'doc' / lang / 'development.md', rf'(^- \*\*Android SDK .*?`){re.escape(old)}(?=`)', rf'\g<1>{new}')
        if name != 'gradle':
            replace(ROOT / 'README.md', rf'(^- \*\*Android SDK\*\* .*?`){re.escape(old)}(?=`)', rf'\g<1>{new}')
    if name in MIRRORS:
        key = MIRRORS[name]
        replace(LOCK, rf'"{key}": "{re.escape(old)}"', f'"{key}": "{new}"')
    labels = {'gradle': ('Gradle /', 0), 'agp': ('Gradle /', 1), 'kotlin': ('Gradle /', 2), 'ndk': ('Gradle /', 3),
              'composeBom': ('Compose BOM', 0),
              'activityCompose': ('Compose BOM', 1), 'datastore': ('Compose BOM', 2),
              'mlkitGenai': ('ML Kit GenAI', 0), 'mlkitGenaiPrompt': ('ML Kit GenAI', 1),
              'mlkitTranslate': ('ML Kit (', 0), 'mlkitDigitalInk': ('ML Kit (', 1)}
    if name in labels:
        label, index = labels[name]
        for lang in ('en-us', 'zh-cn'):
            path = ROOT / 'doc' / lang / 'README.md'
            def change_row(match):
                """Select the correct member of a grouped version table row."""
                columns = match.group().split('|')
                cell = columns[2].strip().split(' / ')
                if cell[index] != old:
                    raise ValueError(f'{lang}: {name} table is stale')
                cell[index] = new
                columns[2] = ' ' + ' / '.join(cell) + ' '
                return '|'.join(columns)
            prefix = r'ML Kit ?[(（]' if label == 'ML Kit (' else re.escape(label)
            replace(path, rf'^\| {prefix}.*$', change_row)
    if name.startswith('mlkit'):
        position = ['mlkitGenai', 'mlkitGenaiPrompt', 'mlkitTranslate', 'mlkitDigitalInk'].index(name)
        for lang in ('en-us', 'zh-cn'):
            replace(ROOT / 'doc' / lang / 'third-party.md',
                    rf'(^\| Google ML Kit.*?Google Maven (?:[^`]*`[^`]+`){{{position}}}[^`]*`){re.escape(old)}(?=`)',
                    rf'\g<1>{new}')
        marker = ['"', 'prompt ', 'translate ', 'digital ink '][position]
        replace(ROOT / 'app/src/main/java/com/yuanzhe/kotomo/settings/About.kt',
                rf'(^\s+Credit\("Google ML Kit: .*?{marker}){re.escape(old)}(?=[;"])', rf'\g<1>{new}')
    return changes


def apply_changes(changes):
    """Write validated files through same-directory replacements. Roll back every completed edit on failure."""
    previous = {}
    try:
        for path, text in changes.items():
            previous[path] = path.read_bytes()
            stream = tempfile.NamedTemporaryFile(dir=path.parent, delete=False)
            tmp = Path(stream.name)
            try:
                with stream:
                    stream.write(text.encode('utf-8'))
                tmp.chmod(path.stat().st_mode)
                tmp.replace(path)
            finally:
                tmp.unlink(missing_ok=True)
    except BaseException:
        for path, original in previous.items():
            path.write_bytes(original)
        raise


def main():
    """Run one explicit operation. Discovery never modifies the working tree."""
    cli = argparse.ArgumentParser(description=__doc__)
    commands = cli.add_subparsers(dest='command', required=True)
    check = commands.add_parser('check')
    check.add_argument('--source', action='append')
    update = commands.add_parser('update')
    update.add_argument('--source', required=True)
    update.add_argument('--apply', action='store_true')
    offline = commands.add_parser('verify')
    offline.add_argument('--offline', required=True, action='store_true')
    offline.add_argument('--build-only', action='store_true')
    args = cli.parse_args()
    lock = json.loads(LOCK.read_bytes())
    catalog = tomllib.loads(CATALOG.read_text(encoding='utf-8'))
    if args.command == 'verify':
        verify(lock, catalog, not args.build_only)
        return
    checks = current_sources(lock, catalog)
    names = [args.source] if args.command == 'update' else args.source or sorted(checks)
    if not set(names) <= checks.keys():
        cli.error('unknown source')
    failed = False
    with concurrent.futures.ThreadPoolExecutor(max_workers=6) as pool:
        for name, old, new, result in pool.map(inspect_source, [(name, checks[name]) for name in names]):
            print(name, old, new, result, sep='\t')
            failed |= result.startswith('unavailable')
            if args.command == 'update' and result in ('review', 'compatibility review'):
                changes = update_files(name, old, new, catalog)
                for path, text in changes.items():
                    print(''.join(difflib.unified_diff(path.read_text(encoding='utf-8').splitlines(True),
                          text.splitlines(True), fromfile=str(path.relative_to(ROOT)), tofile=str(path.relative_to(ROOT)))))
                if args.apply:
                    apply_changes(changes)
    if failed:
        raise SystemExit(1)


if __name__ == '__main__':
    try:
        main()
    except (OSError, ValueError, subprocess.CalledProcessError) as error:
        sys.exit(str(error))
