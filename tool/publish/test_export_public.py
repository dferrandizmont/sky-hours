import importlib.util
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

spec = importlib.util.spec_from_file_location('export_public', Path(__file__).with_name('export_public.py'))
exporter = importlib.util.module_from_spec(spec)
spec.loader.exec_module(exporter)


class ExportTests(unittest.TestCase):
    def test_tracked_app_and_tools_files_are_accounted_for(self):
        allowed = {line.strip() for line in exporter.ALLOWLIST.read_text(encoding='utf-8').splitlines()
                   if line.strip() and not line.lstrip().startswith('#')}
        excluded = set()  # Exact paths intentionally kept private belong here.
        tracked = set(exporter.git('ls-files', '-z', '--', 'app/', 'tools/').decode().rstrip('\0').split('\0'))
        self.assertEqual([], sorted(tracked - allowed - excluded))

    def test_scanner_rejects_personal_and_secrets(self):
        for data in (b'C:/' + b'Users/name/a', b'C:' + bytes([92]) + b'Users' + bytes([92]) + b'name', b'F:/' + b'Users/name', b'/Users/df' + b'err/x', b'dferrandizmont' + b'@example', b'~/.age' + b'nts/design', b'D:/cla' + b'ves/k.jks', b'-----BEGIN ' + b'PRIVATE KEY-----'):
            with self.subTest(data=data), self.assertRaises(ValueError):
                exporter.scan('file.txt', data)
        for data in (b'https://github.com/dferrandizmont/sky-hours', b'Google (Gmail)'):
            with self.subTest(allowed=data):
                exporter.scan('a.md', data)
        for name in ('key.properties', 'signing.jks', 'signing.keystore', 'docs/store/a', '../outside'):
            with self.subTest(name=name), self.assertRaises(ValueError):
                exporter.scan(name, b'clean')
        exporter.scan('key.properties.example', b'storeFile=/path/to/upload-keystore.jks')

    def test_selection_missing_images_and_exact_blobs(self):
        with tempfile.TemporaryDirectory() as tmp:
            allow = Path(tmp) / 'allowlist'
            allow.write_text('a.txt\ndocs/readme/en/header.png\n', encoding='utf-8')
            def fake_git(*args, **kwargs):
                if args[0] == 'rev-parse': return b'abc\n'
                if args[0] == 'ls-tree': return b'100644 blob 123\ta.txt\0'
                if args[0] == 'cat-file': return b'committed bytes'
                raise AssertionError(args)
            with patch.object(exporter, 'ALLOWLIST', allow), patch.object(exporter, 'git', side_effect=fake_git):
                with self.assertRaises(ValueError): exporter.select('HEAD')
                commit, files = exporter.select('HEAD', True)
                self.assertEqual(commit, 'abc')
                self.assertEqual(files['a.txt'][1], b'committed bytes')
                allow.write_text('a.txt\nmissing.txt\n', encoding='utf-8')
                with self.assertRaises(ValueError): exporter.select('HEAD', True)

    def test_export_creates_public_commit_with_committed_bytes(self):
        with tempfile.TemporaryDirectory() as tmp:
            dest = Path(tmp) / 'public'
            contents = {'file.txt': (b'100644', b'bytes from the commit\n')}
            with patch.object(exporter, 'select', return_value=('source-commit', contents)):
                exporter.export('HEAD', dest)
            self.assertEqual((dest / 'file.txt').read_bytes(), contents['file.txt'][1])
            info = exporter.git('log', '-1', '--format=%an <%ae>|%cn <%ce>', cwd=dest).decode().strip()
            self.assertEqual(info, 'Daniel Mont Ferrandiz <dev@mainshai.com>|Daniel Mont Ferrandiz <dev@mainshai.com>')
            self.assertEqual(exporter.git('remote', cwd=dest), b'')

    def test_destination_occupied_is_never_modified(self):
        with tempfile.TemporaryDirectory() as tmp:
            marker = Path(tmp) / 'keep'
            marker.write_text('safe')
            with self.assertRaises(ValueError): exporter.export('HEAD', tmp)
            self.assertEqual(marker.read_text(), 'safe')


if __name__ == '__main__':
    unittest.main()
