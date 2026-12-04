"""Export only explicitly allowed blobs from a commit into a new public repository."""
import argparse
import os
from pathlib import Path, PurePosixPath
import re
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[2]
ALLOWLIST = Path(__file__).with_name('allowlist.txt')
ENV = {k: v for k, v in os.environ.items() if not k.startswith('GIT_')}
ENV.update({'GIT_CONFIG_NOSYSTEM': '1', 'GIT_CONFIG_GLOBAL': os.devnull,
            'GIT_TERMINAL_PROMPT': '0', 'GIT_ATTR_NOSYSTEM': '1',
            'GIT_CONFIG_COUNT': '4', 'GIT_CONFIG_KEY_0': 'core.hooksPath',
            'GIT_CONFIG_VALUE_0': os.devnull, 'GIT_CONFIG_KEY_1': 'core.attributesFile',
            'GIT_CONFIG_VALUE_1': os.devnull, 'GIT_CONFIG_KEY_2': 'core.fsmonitor',
            'GIT_CONFIG_VALUE_2': 'false', 'GIT_CONFIG_KEY_3': 'safe.directory',
            'GIT_CONFIG_VALUE_3': str(ROOT)})
IDENTITY = {'GIT_AUTHOR_NAME': 'Daniel Mont Ferrandiz', 'GIT_AUTHOR_EMAIL': 'dev@mainshai.com',
            'GIT_COMMITTER_NAME': 'Daniel Mont Ferrandiz', 'GIT_COMMITTER_EMAIL': 'dev@mainshai.com'}
# Assemble markers to avoid matching this scanner's own source.
# Machine paths and the private address; the public account name and the word Gmail are allowed.
PERSONAL = re.compile(b'[a-z]:[/\\\\]users[/\\\\]|users[/\\\\]df' + b'err[/\\\\]|dferrandizmont' + b'@|'
                      + b'[.]agents[/\\\\]|[a-z]:[/\\\\]cla' + b'ves', re.I)
SECRET = re.compile(b'-----BEGIN (?:[A-Z ]+ )?PRIVATE KEY-----|gh[pousr]_[A-Za-z0-9]{20,}|AKIA[A-Z0-9]{16}')
FORBIDDEN = {'.handoff.md', 'release.json', 'docs/spec.md', 'docs/legal/data-safety.md', 'key.properties'}


def git(*args, cwd=ROOT, env=ENV):
    return subprocess.check_output(['git', *args], cwd=cwd, env=env, stderr=subprocess.PIPE)


def safe(name):
    p = PurePosixPath(name)
    lower = name.lower()
    return (bool(name) and name == p.as_posix() and not p.is_absolute()
            and all(x not in ('', '.', '..') for x in p.parts)
            and not re.search(r'[\\\\:\x00-\x1f*?\[\]]', name)
            and lower not in FORBIDDEN and not lower.startswith('docs/store/')
            and not any(x.lower() in ('.git', 'key.properties', '.dev.vars') or x.lower().startswith('.env') for x in p.parts)
            and p.suffix.lower() not in ('.jks', '.keystore', '.pem', '.p12', '.pfx', '.key'))


def scan(name, data):
    if not safe(name) or PERSONAL.search(name.encode()) or PERSONAL.search(data) or SECRET.search(data):
        raise ValueError(f'Prohibited path or content: {name}')


def select(revision, allow_missing_images=False):
    commit = git('rev-parse', '--verify', '--end-of-options', revision + '^{commit}').decode().strip()
    names = [s.strip() for s in ALLOWLIST.read_text(encoding='utf-8').splitlines() if s.strip() and not s.lstrip().startswith('#')]
    if not names or len(set(names)) != len(names) or any(not safe(n) for n in names):
        raise ValueError('Invalid or duplicate allowlist path')
    tree = {}
    for record in git('ls-tree', '-rz', '--full-tree', commit).split(b'\0'):
        if record:
            meta, name = record.split(b'\t', 1)
            mode, kind, oid = meta.split()
            tree[name.decode('utf-8')] = (mode, kind, oid.decode())
    selected = {}
    for name in names:
        if name not in tree:
            if allow_missing_images and name.startswith('docs/readme/') and name.endswith('.png'):
                continue
            raise ValueError(f'Missing from commit: {name}')
        mode, kind, oid = tree[name]
        if kind != b'blob' or mode not in (b'100644', b'100755'):
            raise ValueError(f'Invalid file type: {name}')
        data = git('cat-file', 'blob', oid)
        scan(name, data)
        selected[name] = (mode, data)
    return commit, selected


def export(revision, target, allow_missing_images=False):
    destination = Path(target).absolute()
    if any(p.is_symlink() for p in (destination, *destination.parents)):
        raise ValueError('Destination has a symlink ancestor')
    destination = destination.resolve()
    if destination == ROOT or ROOT in destination.parents or destination in ROOT.parents:
        raise ValueError('Destination must be outside the source tree')
    if destination.exists() and (not destination.is_dir() or any(destination.iterdir())):
        raise ValueError('Destination must be empty')
    commit, selected = select(revision, allow_missing_images)
    destination.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix='.sky-hours-export-', dir=destination.parent) as tmp:
        stage = Path(tmp)
        for name, (mode, data) in selected.items():
            path = stage.joinpath(*PurePosixPath(name).parts)
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(data)
        git('init', '--quiet', '--initial-branch=main', '--template=', str(stage))
        # Later tags and commits in the public clone must not fall back to the private identity.
        git('config', 'user.name', IDENTITY['GIT_AUTHOR_NAME'], cwd=stage)
        git('config', 'user.email', IDENTITY['GIT_AUTHOR_EMAIL'], cwd=stage)
        git('add', '--force', '--all', cwd=stage)
        for name, (mode, _) in selected.items():
            if mode == b'100755':
                git('update-index', '--chmod=+x', '--', name, cwd=stage)
        git('-c', 'commit.gpgSign=false', 'commit', '--quiet', '--no-verify', '-m',
            'Initial public release of Sky Hours', cwd=stage, env=dict(ENV, **IDENTITY))
        tracked = set(git('ls-files', '-z', cwd=stage).decode().rstrip('\0').split('\0'))
        if tracked != set(selected) or git('status', '--porcelain', cwd=stage).strip():
            raise ValueError('Public tree verification failed')
        for name, (_, data) in selected.items():
            if (stage / name).read_bytes() != data or git('show', 'HEAD:' + name, cwd=stage) != data:
                raise ValueError(f'Exported bytes differ: {name}')
        if any(destination.iterdir()):
            raise ValueError('Destination is no longer empty')
        for child in stage.iterdir():
            child.rename(destination / child.name)
    print(f'OK: {len(selected)} files from {commit}; one public commit, no push.')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('revision', help='source commit or ref')
    parser.add_argument('destination', help='empty destination outside source')
    parser.add_argument('--allow-missing-images', action='store_true')
    args = parser.parse_args()
    try:
        export(args.revision, args.destination, args.allow_missing_images)
    except (ValueError, OSError, subprocess.SubprocessError) as error:
        print('ERROR: ' + ('Git operation failed' if isinstance(error, subprocess.SubprocessError) else str(error)), file=sys.stderr)
        return 1
    return 0


if __name__ == '__main__':
    sys.exit(main())
