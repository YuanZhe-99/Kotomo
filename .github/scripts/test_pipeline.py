"""Exercise build and publication decisions offline, without credentials or release writes."""

import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch
from zipfile import ZipFile

import ci
import release as rel

sys.path.insert(0, str(ci.ROOT / 'scripts'))
import deps
import mozc_bundle as mozc


class PipelineTest(unittest.TestCase):
    """Cover classification, required tests, source selection, artifacts and publication guards."""

    def setUp(self):
        """Create a fresh test-owned directory, cleaned up after assertions and failures."""
        scratch = tempfile.TemporaryDirectory()
        self.addCleanup(scratch.cleanup)
        self.folder = Path(scratch.name)
        self.current = rel.version((ci.ROOT / 'app/build.gradle.kts').read_text(encoding='utf-8'))
        self.tag = self.current[0]
        self.commit = 'a' * 40

    def test_classification(self):
        """Require both sides of renames and a usable merge base for documentation shortcuts."""
        self.assertTrue(ci.docs_only(['README.md', 'doc/en-us/engine-contract.md']))
        for path in ('app/file.kt', 'doc/en-us/version-history.md', 'core/a.cc', '.github/a.md', 'scripts/new.py',
                     'new.md', 'doc/en-us/new.md', 'doc/en-us/../build.gradle.kts', 'build-lock.json', 'doc/zh-cn/theme.png'):
            self.assertFalse(ci.docs_only(['README.md', path]), path)
        self.assertFalse(ci.docs_only([]))
        self.assertEqual(ci.classify('workflow_dispatch', {}), 'full')
        self.assertEqual(ci.classify('push', {'before': '0' * 40}), 'full')
        event = {'pull_request': {'base': {'sha': self.commit}, 'head': {'sha': 'b' * 40}}}
        with patch('ci.subprocess.check_output', side_effect=subprocess.CalledProcessError(1, 'git')):
            self.assertEqual(ci.classify('pull_request', event), 'full')
        with patch('ci.subprocess.check_output', side_effect=[self.commit, b'app/a.kt\0README.md\0']) as cmd:
            self.assertEqual(ci.classify('pull_request', event), 'full')
            self.assertIn('--no-renames', cmd.call_args.args[0])

    def test_results(self):
        """Fail on a missing job, skipped task, zero actual cases or absent digest."""
        jobs = {job: {'result': 'success', 'outputs': {'tests': '1', 'cases': '2', 'digest': 'a' * 64}}
                for job in ('classify', 'docs', *ci.FULL)}
        ci.require_results('full', jobs)
        for bad in ('skipped', 'failure', 'cancelled', None):
            with self.assertRaises(ValueError):
                ci.require_results('full', dict(jobs, native={'result': bad}))
        with self.assertRaises(ValueError):
            ci.require_results('full', {n: j for n, j in jobs.items() if n != 'host'})
        for job, key, val in [('host', 'cases', '0'), ('android', 'tests', ''), ('mozc', 'digest', '-')]:
            with self.assertRaises(ValueError):
                ci.require_results('full', dict(jobs, **{job: {'result': 'success', 'outputs': {key: val}}}))
        for job in ci.FULL:
            jobs[job]['result'] = 'skipped'
        ci.require_results('docs', jobs)
        with self.assertRaises(ValueError):
            ci.require_results('', jobs)

    def test_junit_count(self):
        """Count only executed tests and reject even a fully skipped suite."""
        report = self.folder / 'TEST-host.xml'
        report.write_text('<testsuite><testcase><skipped/></testcase></testsuite>')
        with self.assertRaises(ValueError):
            ci.count_tests(self.folder)
        report.write_text('<testsuite><testcase/><testcase><skipped/></testcase></testsuite>')
        self.assertEqual(ci.count_tests(self.folder), 1)

    def test_mozc(self):
        """Check cold and warm bundles, changed compilers, wrong digest, missing ABI and links."""
        with self.assertRaises(ValueError):
            mozc.verify(self.folder)
        for item in mozc.REQUIRED:
            file = self.folder / item
            file.parent.mkdir(parents=True, exist_ok=True)
            file.write_text(item)
        mozc.seal(self.folder, 'host')
        mozc.verify(self.folder, 'host', ci.sha(self.folder / mozc.MANIFEST))
        for host, digest in [('other', None), ('host', '0' * 64)]:
            with self.assertRaises(ValueError):
                mozc.verify(self.folder, host, digest)
        abi = self.folder / 'x86_64/libkotomo_mozc.so'
        abi.write_bytes(b'changed')
        with self.assertRaises(ValueError):
            mozc.verify(self.folder)
        abi.unlink()
        with self.assertRaises(ValueError):
            mozc.verify(self.folder)
        abi.symlink_to(self.folder / 'mozc.data')
        with self.assertRaises(ValueError):
            mozc.verify(self.folder)

    def test_update(self):
        """Choose a common stable Maven version, preview both mirrors and reject downgrades."""
        catalog = deps.tomllib.loads(deps.CATALOG.read_text())
        with patch('deps.maven_versions', side_effect=[{'1.1', '1.2'}, {'1.1', '1.3'}]):
            self.assertEqual(deps.common_release(['a', 'b']), '1.1')
        for name in ['agp', 'composeBom', 'mlkitTranslate', 'mlkitGenaiPrompt']:
            old = catalog['versions'][name]
            with self.assertRaises(ValueError):
                deps.update_files(name, old, '0.0.1', catalog)
            self.assertEqual(deps.update_files(name, old, old, catalog), {})
            preview = deps.update_files(name, old, '9999.0.0', catalog)
            for lang in ['en-us', 'zh-cn']:
                self.assertIn('9999.0.0', preview[ci.ROOT / 'doc' / lang / 'README.md'])
        with self.assertRaises(ValueError):
            deps.version_key('3.0.0-beta1')

    def test_toolchain_preview(self):
        """Preview each managed tool in isolation and reject missing distribution checksums."""
        for name in ('ndk', 'buildTools', 'cmake', 'gradle'):
            old = rel.TOOLS[name] if name != 'gradle' else rel.TOOLS['gradle']['version']
            with patch('deps.fetch', return_value=b'a' * 64):
                changes = deps.update_files(name, old, '9999.0.0', {})
            self.assertIn('9999.0.0', changes[deps.LOCK])
            self.assertEqual(deps.WRAPPER in changes, name == 'gradle')
            self.assertNotIn(deps.CATALOG, changes)
        with patch('deps.fetch', return_value=b'invalid'), self.assertRaises(ValueError):
            deps.update_files('gradle', rel.TOOLS['gradle']['version'], '9999.0.0', {})

    def test_transaction(self):
        """A failed replacement restores the earlier files and leaves no temporary output."""
        first = self.folder / 'first'
        first.write_text('original')
        with self.assertRaises(OSError):
            deps.apply_changes({first: 'not accepted', self.folder / 'absent': 'second'})
        self.assertEqual(first.read_text(), 'original')
        self.assertEqual(list(self.folder.iterdir()), [first])
        deps.apply_changes({first: 'accepted'})
        self.assertEqual(first.read_text(), 'accepted')

    def test_tag(self):
        """Reject lightweight tags, mismatching commits, branches and repeated versions."""
        env = {'GITHUB_REPOSITORY': rel.REPO, 'GITHUB_EVENT_NAME': 'push', 'GITHUB_REF': 'refs/tags/' + self.tag}
        with patch.dict(os.environ, env), patch('release.git', return_value=self.commit):
            with patch('release.api', return_value={'object': {'type': 'commit'}}), self.assertRaises(ValueError):
                rel.guard(self.current, self.commit)
            ref = {'object': {'type': 'tag', 'sha': self.commit}}
            obj = {'tag': self.tag, 'object': {'type': 'commit', 'sha': self.commit}}
            with patch('release.api', side_effect=[ref, obj]), self.assertRaises(ValueError):
                rel.guard(self.current, '0' * 40)
            with patch('release.api', side_effect=[ref, obj, {'status': 'diverged'}]), self.assertRaises(ValueError):
                rel.guard(self.current, self.commit)
            os.environ['GITHUB_EVENT_NAME'] = 'workflow_dispatch'
            with self.assertRaises(ValueError):
                rel.guard(self.current, self.commit)
        rel.newer(('v1.0.0', 18), ('v0.4.1', 17))
        for version in [('v0.4.1', 18), ('v0.4.2', 17), ('v0.4.0', 20), ('v01.0.0', 18)]:
            with self.assertRaises(ValueError):
                rel.newer(version, ('v0.4.1', 17))

    def test_exact_build(self):
        """Ignore forks and pull requests. A newer unsuccessful run prevents a stale release."""
        repo = {'full_name': rel.REPO}
        run = dict(event='push', head_branch='main', repository=repo, head_repository=repo, head_sha=self.commit,
                   path=rel.BUILD, run_attempt=1, run_number=2, id=3, conclusion='success')
        unrelated = [dict(run, event='pull_request'), dict(run, head_branch='test'), dict(run, head_sha='f' * 40),
                     dict(run, head_repository={'full_name': 'another/Kotomo'}), dict(run, path='elsewhere.yml')]
        self.assertIsNone(rel.select_run(unrelated, self.commit))
        latest = dict(run, run_attempt=2, conclusion='failure')
        self.assertEqual(rel.select_run([run, latest, *unrelated], self.commit), latest)
        jobs = [dict(name=n, run_id=3, run_attempt=1, head_sha=self.commit, conclusion='success') for n in
                ('classify', 'docs', 'data', 'native', 'mozc / mozc', 'android', 'host', 'Result')]
        rel.check_jobs(run, jobs)
        for other in (latest, dict(run, run_attempt=2), dict(run, head_sha='b' * 40)):
            with self.assertRaises(ValueError):
                rel.check_jobs(other, jobs)
        with self.assertRaises(ValueError):
            rel.check_jobs(run, jobs[:-1])
        jobs[3]['conclusion'] = 'skipped'
        with self.assertRaises(ValueError):
            rel.check_jobs(run, jobs)

    def test_archive(self):
        """Reject tampering, missing ABIs, mismatched attempts and altered mapping files."""
        archive = self.folder / 'bundle.zip'
        dest = self.folder / 'out'
        with ZipFile(archive, 'w') as z:
            z.writestr('arm64-v8a.apk', 'test')
        for digest in ('invalid', 'sha256:' + ci.sha(archive)):
            with self.assertRaises(ValueError):
                rel.extract(archive, {'digest': digest}, dest)
        with ZipFile(archive, 'w') as z:
            for name in rel.FILES | {'manifest.json'}:
                z.writestr(name, 'test')
        rel.extract(archive, {'digest': 'sha256:' + ci.sha(archive)}, dest)
        expected = rel.identity(self.commit, 10, 1, self.current)
        inputs = dict.fromkeys(('mozc', 'data', 'dependencies'), 'a' * 64)
        (dest / 'manifest.json').write_text(json.dumps(dict(expected, files=rel.records(dest), inputs=inputs)))
        with patch('release.check_apk') as inspect:
            rel.verify(dest, expected, self.current)
            self.assertEqual(inspect.call_count, 2)
            with self.assertRaises(ValueError):
                rel.verify(dest, dict(expected, attempt=2), self.current)
            (dest / 'mapping.txt').write_bytes(b'corrupt')
            with self.assertRaises(ValueError):
                rel.verify(dest, expected, self.current)

    def test_expired_build(self):
        """Only the original successful main run can be rebuilt, and signing requires its new attempt."""
        repo = {'full_name': rel.REPO}
        run = dict(event='push', head_branch='main', repository=repo, head_repository=repo, head_sha=self.commit,
                   status='completed', path=rel.BUILD, run_attempt=1, run_number=2, id=3, conclusion='success')
        previous = dict(name='kotomo-release-3-1', expired=True)
        fresh = dict(name='kotomo-release-3-2', expired=False, digest='sha256:' + 'a' * 64,
                     workflow_run={'id': 3, 'head_sha': self.commit})
        expired = [{'workflow_runs': [run]}, {'jobs': []}, {'artifacts': [previous]}]
        rebuilt = [{'workflow_runs': [dict(run, run_attempt=2)]}, {'jobs': []}, {'artifacts': [fresh]}]
        with patch('release.check_jobs'), patch('release.api', side_effect=expired + rebuilt), patch('release.gh') as gh:
            result, item = rel.authenticate(self.commit)
            gh.assert_called_once_with('api', '-X', 'POST', f'repos/{rel.REPO}/actions/runs/3/rerun')
            self.assertEqual((result['run_attempt'], item), (2, fresh))
        with patch('release.check_jobs'), patch('release.api', side_effect=expired), patch('release.gh') as gh:
            with self.assertRaises(ValueError):
                rel.authenticate(self.commit, allow_rerun=False)
            gh.assert_not_called()
        fresh['workflow_run']['head_sha'] = 'b' * 40
        with patch('release.check_jobs'), patch('release.api', side_effect=rebuilt), self.assertRaises(ValueError):
            rel.authenticate(self.commit)

    def test_early_tag(self):
        """Stop waiting when an eligible full push does not arrive before the deadline."""
        with patch('release.time.monotonic', side_effect=[0, 1, 10000]), patch('release.time.sleep') as wait, \
                patch('release.api', return_value={'workflow_runs': []}), self.assertRaises(ValueError):
            try:
                rel.authenticate(self.commit)
            finally:
                wait.assert_called_once_with(30)

    def test_signed(self):
        """An empty signer result cannot validate an APK."""
        with patch('release.sdk', return_value=subprocess.CompletedProcess([], 0, stdout='')), self.assertRaises(ValueError):
            rel.certificate(self.folder / 'test.apk')

    def test_draft(self):
        """Allow identical draft recovery and stop on a conflict or already public release."""
        files = {name: (123, 'sha256:' + 'b' * 64) for name in rel.names(self.tag).values()}
        assets = [dict(name=name, size=size, digest=digest, state='uploaded') for name, (size, digest) in files.items()]
        draft = dict(draft=True, name='Kotomo ' + self.tag, tag_name=self.tag, prerelease=False,
                     body=rel.notes(self.tag), assets=assets[:1])
        self.assertEqual(rel.audit(draft, self.tag, files, True, True), {assets[1]['name']})
        self.assertFalse(rel.audit(dict(draft, assets=assets), self.tag, files, True))
        for wrong in [dict(draft, draft=False), dict(draft, body='other'), dict(draft, assets=assets * 2),
                      dict(draft, assets=[dict(assets[0], digest='wrong')]), dict(draft, assets=[dict(assets[0], size=1)])]:
            with self.assertRaises(ValueError):
                rel.audit(wrong, self.tag, files, True, True)
