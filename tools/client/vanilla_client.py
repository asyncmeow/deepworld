#!/usr/bin/env python3
"""Download and launch a plain vanilla 26.4 client (no Fabric, no Deep World) for profiling.

It joins the test server (localhost:25566, offline mode) straight away through quick play.
Nothing here touches the owner's server or the official launcher's folders.

  tools/client/vanilla_client.py setup            # download client jar, libraries and assets
  tools/client/vanilla_client.py launch [--name Profiler] [--jfr out.jfr] [--server localhost:25566]

Files:
  run-client/            game directory (options.txt, servers.dat, logs)
  run-client/libraries/  libraries and natives jars
  ~/.gradle/caches/fabric-loom/assets/  assets (shared with Loom, same layout as the launcher)
"""
import argparse, hashlib, json, os, platform, struct, subprocess, sys, urllib.request, uuid
from concurrent.futures import ThreadPoolExecutor

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
MANIFEST = os.path.expanduser('~/.gradle/caches/fabric-loom/26.4/mojang_minecraft_info.json')
GAME_DIR = os.path.join(ROOT, 'run-client')
LIB_DIR = os.path.join(GAME_DIR, 'libraries')
ASSETS = os.path.expanduser('~/.gradle/caches/fabric-loom/assets')
CLIENT_JAR = os.path.join(GAME_DIR, 'client-26.4.jar')


def sha1(path):
    h = hashlib.sha1()
    with open(path, 'rb') as f:
        for chunk in iter(lambda: f.read(1 << 20), b''):
            h.update(chunk)
    return h.hexdigest()


def fetch(url, path, want_sha1=None):
    if os.path.exists(path) and (want_sha1 is None or sha1(path) == want_sha1):
        return False
    os.makedirs(os.path.dirname(path), exist_ok=True)
    tmp = path + '.part'
    with urllib.request.urlopen(url) as r, open(tmp, 'wb') as f:
        while chunk := r.read(1 << 20):
            f.write(chunk)
    if want_sha1 and sha1(tmp) != want_sha1:
        os.remove(tmp)
        raise RuntimeError(f'sha1 mismatch for {url}')
    os.replace(tmp, path)
    return True


def os_name():
    return {'Darwin': 'osx', 'Linux': 'linux', 'Windows': 'windows'}[platform.system()]


def allowed(rules):
    if not rules:
        return True
    ok = False
    for r in rules:
        if 'features' in r:
            continue
        match = 'os' not in r or r['os'].get('name') in (None, os_name())
        if 'os' in r and 'arch' in r['os']:
            match = match and r['os']['arch'] == platform.machine()
        if match:
            ok = r['action'] == 'allow'
    return ok


def libraries(manifest):
    out = []
    for lib in manifest['libraries']:
        if not allowed(lib.get('rules')):
            continue
        art = lib.get('downloads', {}).get('artifact')
        if art:
            out.append(art)
    return out


def setup():
    m = json.load(open(MANIFEST))
    jobs = [(m['downloads']['client']['url'], CLIENT_JAR, m['downloads']['client']['sha1'])]
    jobs += [(a['url'], os.path.join(LIB_DIR, a['path']), a['sha1']) for a in libraries(m)]
    ai = m['assetIndex']
    idx_path = os.path.join(ASSETS, 'indexes', ai['id'] + '.json')
    fetch(ai['url'], idx_path, ai['sha1'])
    for obj in json.load(open(idx_path))['objects'].values():
        h = obj['hash']
        jobs.append((f'https://resources.download.minecraft.net/{h[:2]}/{h}',
                     os.path.join(ASSETS, 'objects', h[:2], h), h))
    lc = m['logging']['client']['file']
    jobs.append((lc['url'], os.path.join(GAME_DIR, lc['id']), lc['sha1']))
    print(f'{len(jobs)} files to check')
    done = [0, 0]

    def run(job):
        got = fetch(*job)
        done[0] += 1
        done[1] += got
        if done[0] % 500 == 0:
            print(f'  {done[0]}/{len(jobs)} checked, {done[1]} downloaded', flush=True)

    with ThreadPoolExecutor(16) as ex:
        list(ex.map(run, jobs))
    print(f'done: {done[1]} downloaded')


# --- client config ---------------------------------------------------------------------------

def nbt_string(s):
    b = s.encode('utf-8')
    return struct.pack('>H', len(b)) + b


def write_servers_dat(address):
    """servers.dat with one entry that accepts server resource packs (no prompt)."""
    entry = (b'\x08' + nbt_string('name') + nbt_string('Deep World test')
             + b'\x08' + nbt_string('ip') + nbt_string(address)
             + b'\x01' + nbt_string('acceptTextures') + b'\x01'
             + b'\x00')
    root = (b'\x0a' + nbt_string('')
            + b'\x09' + nbt_string('servers') + b'\x0a' + struct.pack('>i', 1) + entry
            + b'\x00')
    with open(os.path.join(GAME_DIR, 'servers.dat'), 'wb') as f:
        f.write(root)


DEFAULT_OPTIONS = {
    # Skip first-run screens and keep running unfocused.
    'onboardAccessibility': 'false',
    'skipMultiplayerWarnings': 'true',
    'joinedFirstServer': 'true',
    'tutorialStep': 'none',
    'pauseOnLostFocus': 'false',
    'narrator': '0',
    # Match the test server, cap frames so the client doesn't draw more power than it needs.
    'renderDistance': '8',
    'simulationDistance': '6',
    'maxFps': '60',
    'inactivityFpsLimit': '"minimized"',  # the default "afk" drops to 30 then 10 fps without input
    'enableVsync': 'false',
    'soundCategory_master': '0.0',
    'fullscreen': 'false',
}


def write_options(extra):
    path = os.path.join(GAME_DIR, 'options.txt')
    opts = {}
    if os.path.exists(path):
        for line in open(path):
            if ':' in line:
                k, v = line.rstrip('\n').split(':', 1)
                opts[k] = v
    opts.update(DEFAULT_OPTIONS)
    opts.update(extra)
    with open(path, 'w') as f:
        for k, v in opts.items():
            f.write(f'{k}:{v}\n')


def launch(args):
    m = json.load(open(MANIFEST))
    os.makedirs(GAME_DIR, exist_ok=True)
    write_servers_dat(args.server)
    write_options(dict(kv.split('=', 1) for kv in args.option))
    cp = [os.path.join(LIB_DIR, a['path']) for a in libraries(m)] + [CLIENT_JAR]
    missing = [p for p in cp if not os.path.exists(p)]
    if missing:
        sys.exit(f'missing {len(missing)} files, run setup first (e.g. {missing[0]})')
    natives = os.path.join(GAME_DIR, 'natives')
    offline_uuid = uuid.UUID(bytes=hashlib.md5(('OfflinePlayer:' + args.name).encode()).digest(), version=3)
    jvm = ['-XstartOnFirstThread'] if os_name() == 'osx' else []
    jvm += ['-Xmx4G', '-XX:+UseZGC', '-XX:+UseCompactObjectHeaders',
            '-XX:StackShadowPages=32', '--enable-native-access=ALL-UNNAMED',
            '--add-exports', 'java.base/jdk.internal.misc=ALL-UNNAMED',
            f'-Djava.library.path={natives}/java', f'-Djna.tmpdir={natives}/jna',
            f'-Dorg.lwjgl.system.SharedLibraryExtractPath={natives}/lwjgl',
            f'-Dio.netty.native.workdir={natives}/netty',
            '-Dminecraft.launcher.brand=deepworld-profiler', '-Dminecraft.launcher.version=1',
            '-Dlog4j.configurationFile=' + os.path.join(GAME_DIR, m['logging']['client']['file']['id'])]
    if args.shots:
        # Screenshot agent (tools/client/shotagent): files <name>.req in run-client/shot-requests become
        # run-client/screenshots/<name>.png, with the HUD hidden. Build it with tools/client/shotagent/build.sh.
        agent = os.path.join(GAME_DIR, 'shotagent.jar')
        if not os.path.exists(agent):
            sys.exit('run tools/client/shotagent/build.sh first')
        jvm.append('-javaagent:' + agent)
    if args.jfr:
        jvm.append(f'-XX:StartFlightRecording=filename={os.path.abspath(args.jfr)},settings=profile,dumponexit=true')
    game = ['--username', args.name, '--version', '26.4', '--gameDir', GAME_DIR,
            '--assetsDir', ASSETS, '--assetIndex', m['assetIndex']['id'],
            '--uuid', str(offline_uuid).replace('-', ''), '--accessToken', '0',
            '--userType', 'legacy', '--versionType', 'release',
            '--width', str(args.width), '--height', str(args.height),
            '--quickPlayPath', os.path.join(GAME_DIR, 'quickplay.json'),
            '--quickPlayMultiplayer', args.server]
    if args.jfr:
        game.append('--jfrProfile')  # Minecraft's own JFR events (FPS, packets) into run-client/debug/
    cmd = [args.java, *jvm, '-cp', os.pathsep.join(cp), m['mainClass'], *game]
    log = open(os.path.join(GAME_DIR, 'client-stdout.log'), 'w')
    env = dict(os.environ)
    if args.shots:
        # Played by the agent, so it opens behind other windows and leaves the keyboard and mouse alone.
        env.update(SDL_MAC_BACKGROUND_APP='1', SDL_WINDOW_ACTIVATE_WHEN_SHOWN='0', SDL_WINDOW_ACTIVATE_WHEN_RAISED='0')
    p = subprocess.Popen(cmd, cwd=GAME_DIR, env=env, stdout=log, stderr=subprocess.STDOUT)
    with open(os.path.join(GAME_DIR, 'client.pid'), 'w') as f:
        f.write(str(p.pid))
    print(f'client started, pid {p.pid}; log run-client/client-stdout.log and run-client/logs/latest.log')
    if args.wait:
        sys.exit(p.wait())


def main():
    ap = argparse.ArgumentParser()
    sub = ap.add_subparsers(dest='cmd', required=True)
    sub.add_parser('setup')
    lp = sub.add_parser('launch')
    lp.add_argument('--name', default='Profiler')
    lp.add_argument('--server', default='localhost:25566')
    lp.add_argument('--jfr')
    lp.add_argument('--java', default='java')
    lp.add_argument('--width', type=int, default=1280)
    lp.add_argument('--height', type=int, default=720)
    lp.add_argument('--option', action='append', default=[], help='options.txt key=value')
    lp.add_argument('--wait', action='store_true')
    lp.add_argument('--shots', action='store_true', help='load the screenshot agent')
    a = ap.parse_args()
    setup() if a.cmd == 'setup' else launch(a)


if __name__ == '__main__':
    main()
