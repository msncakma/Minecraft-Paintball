#!/usr/bin/env python3
"""Run the packaged Paintball startup matrix on the isolated worker."""
import argparse
import fcntl
import hashlib
import io
import json
import os
from pathlib import Path
import pwd
import re
import secrets
import shutil
import signal
import socket
import subprocess
import sys
import tempfile
import time
from types import SimpleNamespace
import unittest
import zipfile

from stage6_smoke_schematic import write_smoke_schematic


BRANCHES = {
    "glow-disabled": (False, False),
    "glow-enabled-no-protocollib": (True, False),
    "glow-enabled-protocollib": (True, True),
}
MARIADB_PORT = 34647
MARIADB_SCHEMA = "pb"
MARIADB_BRANCH = "mariadb"
PLUGIN = "MinecraftPaintball"
GLOW_REQUIRED = "Takım arkadaşı parlaması için etkin ProtocolLib 5.4.0 gerekiyor."
GLOW_ACTIVE = "Takım arkadaşı parlaması etkin (ProtocolLib 5.4.0)."
FAWE = "FastAsyncWorldEdit-Bukkit-2.9.2.jar"
PAPI = "PlaceholderAPI-2.12.3.jar"
PROTOCOL_JAR = "ProtocolLib.jar"
PRESENTATION_BRANCH = "presentation"
PRESENTATION_STAGE = Path("paintball-nightly-stage7/staged-configs")
EVENT_PLUGIN_DIR = Path("/home/worker/etkinlik/plugins")
PRESENTATION_JARS = {
    "TAB v6.1.0.jar": ("TAB", "6.1.0", None),
    "msnChat-1.0.0-SNAPSHOT.jar": ("msnChat", "1.0.0-SNAPSHOT", "1.20"),
}
PRESENTATION_CONFIGS = (
    "Paintball/config.yml", "TAB/config.yml", "TAB/groups.yml", "TAB/users.yml",
    "TAB/animations.yml", "msnChat/config.yml",
)
PROTOCOL_RELEASE_SHA256 = "ee2e7ab9b5386f2d103081c4d108e61b1035df2ca692b53d6e2409fb1f5caccf"
PROTOCOL_BYTE_BUDDY_CLASS = (
    "com/comphenix/net/bytebuddy/dynamic/scaffold/subclass/ConstructorStrategy.class"
)
LOG_RECORD = re.compile(
    r"^\[(?:[0-9]{2}:[0-9]{2}:[0-9]{2} |[^\[\]\r\n]+/)"
    r"(?P<level>[A-Z]+)\]: (?P<message>[^\r\n]*)\r?$",
    re.M,
)


def require(condition, message):
    if not condition:
        raise ValueError(message)


def checked_path(path, directory=False):
    path = path.absolute()
    require(path.resolve(strict=True) == path, f"Use a canonical, non-symlink path: {path}")
    require(path.is_dir() if directory else path.is_file(), f"Wrong file type: {path}")
    return path


def private_directory(path):
    path = checked_path(path, directory=True)
    info = path.stat()
    require(info.st_uid == os.getuid() and info.st_mode & 0o7777 == 0o700,
            f"Expected a worker-owned directory with mode 0700: {path}")
    return path


def copy_file(source, destination):
    checked_path(source)
    destination.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(source, destination)


def copy_cache(donor, seed):
    for name in ("libraries", "versions"):
        root = checked_path(donor / name, directory=True)
        jars = []
        for parent, directories, files in os.walk(root, followlinks=False):
            for directory in directories:
                checked_path(Path(parent) / directory, directory=True)
            jars.extend(Path(parent) / file for file in files if file.endswith(".jar"))
        require(jars, f"No cached JARs under {root}")
        for jar in jars:
            copy_file(jar, seed / jar.relative_to(donor))

    mojang = donor / "cache/mojang_1.20.4.jar"
    if mojang.exists() or mojang.is_symlink():
        copy_file(mojang, seed / mojang.relative_to(donor))


def java_binary(explicit):
    homes = [Path(explicit)] if explicit else [
        *(Path(os.environ[key]) for key in ("JAVA_HOME", "JDK_HOME") if os.environ.get(key)),
        *sorted(Path("/usr/lib/jvm").glob("*")),
        *sorted(Path.home().glob(".sdkman/candidates/java/*")),
        *sorted(Path.home().glob("workspace/jdks/*")),
    ]
    on_path = shutil.which("java")
    if not explicit and on_path:
        homes.append(Path(on_path).resolve().parent.parent)
    for home in homes:
        java = home / "bin/java"
        release = home / "release"
        if java.is_file() and os.access(java, os.X_OK) and release.is_file():
            if re.search(r'^JAVA_VERSION="(?:17|21)(?:[.+"-])', release.read_text(), re.M):
                return java.resolve()
    raise ValueError("Worker Java 17 or 21 required. Supply its JDK home with --java-home.")


def plugin_metadata(jar, name, version=None, api_version=None):
    with zipfile.ZipFile(jar) as archive:
        metadata = archive.read("plugin.yml").decode("utf-8")
        for key, value in (("name", name), ("version", version), ("api-version", api_version)):
            if value is not None:
                literal = re.escape(value)
                pattern = rf"""^{key}:[ \t]*(?:{literal}|'{literal}'|"{literal}")[ \t]*(?:#.*)?\r?$"""
                require(re.search(pattern, metadata, re.M), f"{jar} must declare {key} {value}")
        if name == PLUGIN:
            require(re.search(r"^softdepend:[^\n]*\bProtocolLib\b", metadata, re.M),
                    "Packaged plugin is missing the ProtocolLib soft dependency")
            require(not any("com/comphenix/protocol/" in entry for entry in archive.namelist()),
                    "Packaged plugin contains ProtocolLib classes")


def validate_protocol_release(jar):
    try:
        plugin_metadata(jar, "ProtocolLib", "5.4.0")
        with zipfile.ZipFile(jar) as archive:
            require(PROTOCOL_BYTE_BUDDY_CLASS in archive.namelist(),
                    f"Missing embedded Byte Buddy class {PROTOCOL_BYTE_BUDDY_CLASS}")
        with jar.open("rb") as handle:
            require(hashlib.file_digest(handle, "sha256").hexdigest() == PROTOCOL_RELEASE_SHA256,
                    "SHA-256 differs from the official GitHub release asset")
    except (OSError, ValueError, zipfile.BadZipFile, KeyError) as error:
        raise ValueError(
            f"{jar}: --protocol-jar requires the full official GitHub ProtocolLib 5.4.0 "
            f"release asset ({PROTOCOL_JAR}): {error}"
        ) from error


def prepare(seed, args, donor, fixture_root):
    schematic_dir = seed / "smoke-schematics"
    if args.synthetic_fixture:
        examples = Path(__file__).resolve().parent.parent / "examples/stage6-paper-smoke"
        for name in ("arenas.yml", "lobbies.yml"):
            copy_file(examples / name, seed / "plugins" / PLUGIN / name)
        schematic_dir.mkdir()
        write_smoke_schematic(schematic_dir / "smoke.schem")
    else:
        for source in (args.arenas, args.lobbies, *args.schematic,
                       *((args.region_dir,) if args.region_dir else ())):
            if not source.absolute().is_relative_to(donor):
                require(source.absolute().is_relative_to(fixture_root),
                        f"Fixture input must be under the donor or {fixture_root}: {source}")
                private_directory(fixture_root)
        require(len({source.name for source in args.schematic}) == len(args.schematic),
                "Schematic basenames must be unique")
        for source in args.schematic:
            require(source.suffix in (".schem", ".schematic"), f"Expected a schematic: {source}")
            copy_file(source, schematic_dir / source.name)
        for source, name in ((args.arenas, "arenas.yml"), (args.lobbies, "lobbies.yml")):
            require(source.name == name, f"Expected an explicit path to {name}")
            copy_file(source, seed / "plugins" / PLUGIN / name)

    if args.region_dir:
        region = checked_path(args.region_dir, directory=True)
        require(region.name == "region", "Use a fixture world's region directory")
        files = sorted(path for path in region.iterdir()
                       if re.fullmatch(r"(?:r\.-?\d+\.-?\d+\.mca|c\.-?\d+\.-?\d+\.mcc)", path.name))
        require(any(path.suffix == ".mca" for path in files), f"No region files in {region}")
        for source in files:
            copy_file(source, seed / args.world_name / "region" / source.name)

    copy_file(donor / "paper.jar", seed / "paper.jar")
    copy_cache(donor, seed)
    for name in (FAWE, PAPI):
        copy_file(donor / "plugins" / name, seed / "plugins" / name)
    copy_file(args.jar, seed / "plugins" / f"{PLUGIN}.jar")
    staged_jar = seed / "plugins" / f"{PLUGIN}.jar"
    plugin_metadata(staged_jar, PLUGIN)
    with staged_jar.open("rb") as handle:
        return hashlib.file_digest(handle, "sha256").hexdigest()


def configure(server, args, glow, backend="local"):
    (server / "eula.txt").write_text("eula=true\n")
    (server / "server.properties").write_text(
        "server-ip=127.0.0.1\n"
        f"server-port={args.port}\nlevel-name={args.world_name}\n"
        "online-mode=false\nenforce-secure-profile=false\n"
        "white-list=true\nenforce-whitelist=true\n"
        "enable-query=false\nenable-rcon=false\nenable-status=false\n"
        "allow-nether=false\nview-distance=3\nsimulation-distance=3\n"
        "level-seed=604\nmotd=Isolated Paintball Stage 6 smoke\n"
    )
    (server / "bukkit.yml").write_text("settings:\n  allow-end: false\n")
    (server / "plugins" / PLUGIN / "config.yml").write_text(
        "schematics-folder: smoke-schematics\n"
        f"presentation:\n  teammate-glow: {str(glow).lower()}\n"
        f"persistence:\n  backend: {backend}\n"
    )
    for name in ("whitelist", "ops", "usercache"):
        (server / f"{name}.json").write_text("[]\n")
    for name in ("home", "tmp"):
        (server / name).mkdir()


def validate_presentation_flags(parser, args):
    if (args.presentation_stage is None) != (args.event_plugin_dir is None):
        parser.error("--presentation-stage and --event-plugin-dir must be supplied together")
    if args.event_plugin_dir is not None and args.event_plugin_dir != EVENT_PLUGIN_DIR:
        parser.error(f"--event-plugin-dir must be {EVENT_PLUGIN_DIR}")


def presentation_input_hashes(paths):
    hashes = {}
    for path in paths:
        with checked_path(path).open("rb") as stream:
            hashes[path] = hashlib.file_digest(stream, "sha256").hexdigest()
    return hashes


def stage_presentation(server, stage, event_plugins):
    # Use the same YAML library as Stage 7, only when presentation is requested.
    try:
        from ruamel.yaml import YAML
    except ImportError:
        raise ValueError("Use the Stage 7 Python environment for --presentation-stage") from None
    from ruamel.yaml.error import YAMLError

    yaml = YAML(typ="safe", pure=True)
    yaml.default_flow_style = False
    yaml.sort_base_mapping_type_on_output = False
    configs = {}
    for name in PRESENTATION_CONFIGS:
        source = checked_path(stage / name)
        try:
            config = yaml.load(source)
        except (YAMLError, UnicodeError):
            raise ValueError(f"Cannot parse staged {name}. Inspect it privately.") from None
        if config is None and name == "TAB/users.yml":
            config = {}
        require(isinstance(config, dict), f"Staged {name} must be a YAML mapping")
        configs[name] = config

    paintball = configs.pop("Paintball/config.yml").get("presentation")
    expected = {"teammate-glow": True, "bukkit-sidebar": False, "external-chat": True}
    require(isinstance(paintball, dict) and all(paintball.get(key) is value
                                               for key, value in expected.items()),
            "Expected Stage 7 Paintball presentation settings")
    configs[f"{PLUGIN}/config.yml"] = {
        "schematics-folder": "smoke-schematics",
        "presentation": {key: paintball[key] for key in expected},
        "persistence": {"backend": "local"},
    }

    tab = configs["TAB/config.yml"]
    tab["enable-mysql"] = False
    for key in ("mysql", "proxy-support", "global-playerlist"):
        tab[key] = {"enabled": False}
    chat = configs["msnChat/config.yml"]
    configs["msnChat/config.yml"] = {
        key: chat[key] for key in (
            "format", "permissions", "sprites", "aliases", "auto-capitalize", "mentions",
            "bedrock", "console", "chat-toggle", "custom-commands", "chat-triggers",
        ) if key in chat
    }
    require(isinstance(chat.get("format"), str), "Expected a staged msnChat format")

    for name, metadata in PRESENTATION_JARS.items():
        destination = server / "plugins" / name
        copy_file(event_plugins / name, destination)
        plugin_metadata(destination, *metadata)
    for name, config in configs.items():
        destination = server / "plugins" / name
        destination.parent.mkdir(parents=True, exist_ok=True)
        with destination.open("w", encoding="utf-8") as stream:
            yaml.dump(config, stream)


def read_log(path):
    return path.read_text(encoding="utf-8", errors="replace")


def wait_for_start(child, log, timeout):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        require(child.poll() is None, f"Paper exited during startup ({child.returncode})")
        if re.search(r'\bDone \([^)]+\)! For help, type "help"', read_log(log)):
            return
        time.sleep(0.5)
    raise ValueError(f"Paper startup exceeded {timeout}s")


def stop(child):
    requested = False
    try:
        if child.poll() is None:
            try:
                child.stdin.write(b"stop\n")
                child.stdin.flush()
                requested = True
            except BrokenPipeError:
                pass
        child.wait(timeout=45)
        return requested
    except subprocess.TimeoutExpired:
        child.terminate()
        try:
            child.wait(timeout=5)
        except subprocess.TimeoutExpired:
            child.kill()
            child.wait(timeout=5)
        return False
    finally:
        child.stdin.close()


def verify(log, args, glow, protocol, backend="local"):
    records = list(LOG_RECORD.finditer(log))
    parsed = {(record["level"], record["message"].rstrip(" \t")) for record in records}

    def message(plugin, level, value):
        return (level, f"[{plugin}] {value}") in parsed

    stopping = next((record for record in records
                     if record["level"] == "INFO"
                     and record["message"].rstrip(" \t") == "Stopping server"), None)
    before_stop = log[:stopping.start()] if stopping else log
    checks = {
        "paper_1_20_4": bool(re.search(r"This server is running Paper .*\(MC: 1\.20\.4\)", log)),
        "loopback_listener": bool(re.search(
            rf"Starting Minecraft server on 127\.0\.0\.1:{args.port}\s*$", log, re.M
        )),
        "paintball_enable": any(
            level == "INFO" and re.fullmatch(r"\[MinecraftPaintball\] Enabling MinecraftPaintball v\S+", value)
            for level, value in parsed
        ),
        "paintball_enable_completed": message(
            PLUGIN, "INFO", "PlaceholderAPI için Paintball alanları eklendi."
        ),
        "arena_count": message(PLUGIN, "INFO", f"Loaded {args.arena_count} arenas"),
        "lobby_count": message(PLUGIN, "INFO", f"Loaded {args.lobby_count} lobbies"),
        f"{backend}_backend": message(PLUGIN, "INFO", f"Paintball istatistik deposu: {backend}")
        and (backend == "local" or not message(PLUGIN, "INFO", "Paintball istatistik deposu: local")),
        "protocol_enable_expected": message("ProtocolLib", "INFO", "Enabling ProtocolLib v5.4.0") == protocol,
        "protocol_absent_when_expected": protocol or not re.search(
            r"\[ProtocolLib\]|(?:^|[ ,])ProtocolLib \(5\.4\.0\)", log, re.M
        ),
        "glow_dependency_warning_expected": message(PLUGIN, "WARN", GLOW_REQUIRED) == (glow and not protocol),
        "glow_activation_expected": message(PLUGIN, "INFO", GLOW_ACTIVE) == (glow and protocol),
        "no_glow_initialization_warning": not re.search(
            r"Takım arkadaşı parlaması (?:başlatılamadı|için hedef sunucu)", log
        ),
        "no_severe_errors": not any(level in {"ERROR", "SEVERE", "FATAL"} for level, _ in parsed)
        and not re.search(
            r"Error occurred while (?:enabling|disabling)|"
            r"Could not load (?:arena|lobby)|Kayıtlı arena bulunamadı:", log
        ),
        "shutdown_logged": stopping is not None and any(
            record.start() > stopping.start() and record["level"] == "INFO"
            and re.fullmatch(r"\[MinecraftPaintball\] Disabling MinecraftPaintball v\S+",
                             record["message"].rstrip(" \t"))
            for record in records
        ),
        "paintball_not_disabled_early": f"[{PLUGIN}] Disabling {PLUGIN} v" not in before_stop,
        "protocol_not_disabled_early": "[ProtocolLib] Disabling ProtocolLib v" not in before_stop,
    }
    return checks


def verify_presentation(log):
    records = list(LOG_RECORD.finditer(log))
    done = next((record.start() for record in records if record["level"] == "INFO"
                 and re.match(r'Done \([^)]+\)! For help, type "help"', record["message"])), None)
    stopping = next((record.start() for record in records if record["level"] == "INFO"
                     and record["message"].rstrip() == "Stopping server"), len(log))
    startup = [record["message"].rstrip() for record in records
               if done is not None and record.start() < done and record["level"] == "INFO"]
    checks = {}
    # Paper's Done record follows synchronous enable callbacks. TAB and msnChat
    # also report successful initialization from inside their own callbacks.
    for name, version in (
        ("TAB", r"6\.1\.0"), ("msnChat", r"1\.0\.0-SNAPSHOT"),
        ("PlaceholderAPI", r"2\.12\.3"), ("ProtocolLib", r"5\.4\.0"),
        ("FastAsyncWorldEdit", r"2\.9\.2\S*"), (PLUGIN, r"\S+"),
    ):
        plugin = re.escape(name)
        checks[f"{name}_enabled_before_ready"] = any(
            re.fullmatch(rf"\[{plugin}\] Enabling {plugin} v{version}", message)
            for message in startup
        )
        checks[f"{name}_not_disabled_early"] = f"[{name}] Disabling {name} v" not in log[:stopping]
    checks.update(
        paintball_registration_before_ready=(
            f"[{PLUGIN}] PlaceholderAPI için Paintball alanları eklendi." in startup
        ),
        tab_enable_completed=any(re.fullmatch(r"\[TAB\] Enabled in \d+ms", message)
                                 for message in startup),
        msnchat_enable_completed=(
            "[msnChat] msnChat has been enabled successfully! Folia-supported." in startup
        ),
        msnchat_papi_active="[msnChat] PlaceholderAPI entegrasyonu aktif edildi!" in startup,
        tab_no_config_parse_errors=not re.search(
            r"\[TAB\][^\r\n]*(?:broken (?:syntax|configuration)|YAMLException|"
            r"(?:failed|unable|could not) to (?:parse|load)|syntax error|did not enable)",
            log, re.I,
        ),
    )
    checks["TAB_not_disabled_early"] &= not re.search(r"\[TAB\] Disabled in \d+ms", log[:stopping])
    checks["msnChat_not_disabled_early"] &= "[msnChat] msnChat disabled." not in log[:stopping]
    return checks


def run_branch(server, seed, java, args, glow, protocol, protocol_jar, result, database=None,
               presentation=None):
    shutil.copytree(seed, server)
    if protocol:
        staged_protocol = server / "plugins" / PROTOCOL_JAR
        copy_file(protocol_jar, staged_protocol)
    backend = "mariadb" if database else "local"
    configure(server, args, glow, backend)
    if presentation:
        plugin_metadata(server / "plugins" / PAPI, "PlaceholderAPI", "2.12.3")
        stage_presentation(server, *presentation)
    with socket.socket() as probe:
        probe.bind(("127.0.0.1", args.port))
    log = server / "console.log"
    result["log"] = str(log)
    env = {"PATH": os.defpath, "LANG": "C.UTF-8", "HOME": str(server / "home"),
           "TMPDIR": str(server / "tmp")}
    if database:
        env.update(database.paper_env)
    with log.open("wb") as output:
        child = subprocess.Popen(
            [str(java), "-Xms512M", "-Xmx2G", "-Dfile.encoding=UTF-8",
             "-Dterminal.jline=false", "-Dterminal.ansi=false",
             f"-Duser.home={env['HOME']}", f"-Djava.io.tmpdir={env['TMPDIR']}",
             "-jar", "paper.jar", "--nogui"],
            cwd=server, env=env, stdin=subprocess.PIPE, stdout=output, stderr=subprocess.STDOUT,
            start_new_session=True,
        )
        try:
            wait_for_start(child, log, args.startup_timeout)
            result["startup_complete"] = True
            if database:
                database.wait_for_schema(child, result["database_checks"])
        finally:
            result["clean_stop"] = stop(child)
            result["exit_code"] = child.returncode
            output_log = read_log(log)
            result["checks"] = verify(output_log, args, glow, protocol, backend)
            if presentation:
                result["checks"].update(verify_presentation(output_log))
    failed = [name for name, passed in result["checks"].items() if not passed]
    require(result["clean_stop"] and child.returncode == 0 and not failed,
            f"Paper smoke failed (clean stop={result['clean_stop']}, exit={child.returncode}, checks={failed})")


def verify_db_identity(output, data):
    require(output.rstrip("\r\n") == f"{data}/\t{MARIADB_PORT}\t127.0.0.1",
            "Private MariaDB socket returned an unexpected datadir, port, or bind address")


def schema_checks(output):
    version, _, count = output.rstrip("\r\n").partition("\t")
    return {"schema_version_1": version == "1", "round_results_readable_and_empty": count == "0"}


class PrivateMariaDB:
    def __init__(self, root, tools, result):
        self.root = root
        self.tools = checked_path(tools.expanduser(), directory=True)
        self.result = result
        self.data = root / "data"
        self.socket = root / "db.sock"
        require(len(os.fsencode(self.socket)) <= 107, "Private MariaDB socket path is too long")
        self.admin = pwd.getpwuid(os.getuid()).pw_name
        require(self.admin != "root" and os.geteuid() != 0,
                "Private MariaDB requires the unprivileged worker account")
        self.child = None
        self.identified = False
        self.paper_env = {}
        self.env = {
            "PATH": os.defpath, "LANG": "C.UTF-8", "HOME": str(root / "home"),
            "TMPDIR": str(root / "tmp"), "XDG_CACHE_HOME": str(root / "cache"),
            "LD_LIBRARY_PATH": str(self.tools / "lib/x86_64-linux-gnu"),
        }
        self.install, self.daemon, self.client = (
            checked_path(self.tools / name)
            for name in ("bin/mariadb-install-db", "sbin/mariadbd", "bin/mariadb")
        )

    def query(self, sql, timeout):
        try:
            answer = subprocess.run(
                [str(self.client), "--no-defaults", "--protocol=SOCKET", f"--socket={self.socket}",
                 f"--user={self.admin}", "--batch", "--skip-column-names", "--connect-timeout=2"],
                input=sql, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                text=True, cwd=self.root, env=self.env, timeout=timeout,
            )
        except subprocess.TimeoutExpired:
            return None
        return answer.stdout if answer.returncode == 0 else None

    def start(self):
        self.root.mkdir(mode=0o700)
        for path in (self.data, *(Path(self.env[key]) for key in ("HOME", "TMPDIR", "XDG_CACHE_HOME"))):
            path.mkdir(mode=0o700)
        with socket.socket() as probe:
            probe.bind(("127.0.0.1", MARIADB_PORT))
        common = ["--no-defaults", f"--basedir={self.tools}", f"--datadir={self.data}",
                  f"--tmpdir={self.env['TMPDIR']}"]
        install_log = self.root / "install.log"
        self.result["install_log"] = str(install_log)
        with install_log.open("wb") as output:
            bootstrap = subprocess.Popen(
                [str(self.install), *common, "--auth-root-authentication-method=socket",
                 f"--auth-root-socket-user={self.admin}", "--skip-test-db"],
                cwd=self.root, env=self.env, stdin=subprocess.DEVNULL, stdout=output,
                stderr=subprocess.STDOUT, start_new_session=True,
            )
            try:
                require(bootstrap.wait(timeout=90) == 0, "Private MariaDB initialization failed")
            except (subprocess.TimeoutExpired, KeyboardInterrupt) as error:
                # The installer can have a bootstrap server in its dedicated process group.
                try:
                    os.killpg(bootstrap.pid, signal.SIGKILL)
                except ProcessLookupError:
                    pass
                bootstrap.wait(timeout=5)
                if isinstance(error, KeyboardInterrupt):
                    raise
                raise ValueError("Private MariaDB initialization exceeded 90s") from None
        log = self.root / "console.log"
        self.result["log"] = str(log)
        with log.open("wb") as output:
            self.child = subprocess.Popen(
                [str(self.daemon), *common, "--bind-address=127.0.0.1", f"--port={MARIADB_PORT}",
                 f"--socket={self.socket}", f"--pid-file={self.root / 'db.pid'}", "--skip-name-resolve",
                 "--skip-log-bin", "--general-log=0", "--slow-query-log=0", "--log-warnings=1"],
                cwd=self.root, env=self.env, stdin=subprocess.DEVNULL, stdout=output,
                stderr=subprocess.STDOUT, start_new_session=True,
            )
        deadline = time.monotonic() + 30
        while (remaining := deadline - time.monotonic()) > 0:
            require(self.child.poll() is None, "Private MariaDB exited during startup")
            if self.socket.is_socket() and not self.socket.is_symlink():
                identity = self.query("SELECT @@datadir,@@port,@@bind_address;\n", min(2, remaining))
                if identity is not None:
                    verify_db_identity(identity, self.data)
                    require(self.child.poll() is None, "Private MariaDB exited during identity verification")
                    self.identified = True
                    break
            time.sleep(0.2)
        require(self.identified, "Private MariaDB socket did not become ready within 30s")
        self.result["identity_verified"] = True

        user = "pb_" + secrets.token_hex(12)
        password = secrets.token_hex(24)
        # Provision the native password verifier over socket client stdin.
        verifier = hashlib.sha1(hashlib.sha1(password.encode("ascii")).digest()).hexdigest().upper()
        account = f"'{user}'@'127.0.0.1'"
        require(self.query(
            f"CREATE DATABASE {MARIADB_SCHEMA} CHARACTER SET utf8mb4;\n"
            f"CREATE USER {account} IDENTIFIED VIA mysql_native_password USING '*{verifier}';\n"
            f"GRANT SELECT, INSERT, CREATE, DROP, CREATE VIEW ON {MARIADB_SCHEMA}.* TO {account};\n",
            5,
        ) is not None, "Private MariaDB schema or account provisioning failed")
        self.paper_env = {
            "PAINTBALL_DB_URL": f"jdbc:mariadb://127.0.0.1:{MARIADB_PORT}/{MARIADB_SCHEMA}",
            "PAINTBALL_DB_USER": user, "PAINTBALL_DB_PASSWORD": password,
            "PAINTBALL_DB_TLS": "disable",
        }

    def wait_for_schema(self, paper, checks):
        sql = (f"SELECT (SELECT MAX(version) FROM {MARIADB_SCHEMA}.pb_schema),"
               f" (SELECT COUNT(*) FROM {MARIADB_SCHEMA}.pb_round_results);\n")
        deadline = time.monotonic() + 30
        while (remaining := deadline - time.monotonic()) > 0:
            require(paper.poll() is None, "Paper exited while waiting for MariaDB schema")
            require(self.child.poll() is None, "Private MariaDB exited while waiting for schema")
            output = self.query(sql, min(2, remaining))
            checks.update(schema_checks(output or ""))
            if all(checks.values()):
                require(paper.poll() is None, "Paper exited during MariaDB schema verification")
                require(self.child.poll() is None, "Private MariaDB exited during schema verification")
                return
            time.sleep(0.25)
        raise ValueError("MariaDB schema did not reach version 1 with empty readable round results within 30s")

    def stop(self):
        child = self.child
        if child is None:
            return
        try:
            if child.poll() is None and self.identified and self.query("SHUTDOWN;\n", 5) is not None:
                try:
                    child.wait(timeout=15)
                    self.result["clean_stop"] = child.returncode == 0
                    return
                except subprocess.TimeoutExpired:
                    pass
        finally:
            if child.poll() is None:
                child.terminate()
                try:
                    child.wait(timeout=5)
                except subprocess.TimeoutExpired:
                    child.kill()
                    try:
                        child.wait(timeout=5)
                    except subprocess.TimeoutExpired:
                        self.result["shutdown_error"] = "Owned MariaDB process did not exit after SIGKILL"
            self.result.setdefault("clean_stop", False)
            self.result["exit_code"] = child.returncode
            if not self.result["clean_stop"]:
                self.result.setdefault("shutdown_error", "Private MariaDB did not shut down cleanly over its socket")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--jar", type=Path, required=True, help="Hermes-verified packaged Paintball JAR")
    parser.add_argument("--donor", type=Path, required=True)
    parser.add_argument("--synthetic-fixture", action="store_true",
                        help="Stage the checked-in smoke YAML and generate its stone schematic")
    parser.add_argument("--arenas", type=Path)
    parser.add_argument("--lobbies", type=Path)
    parser.add_argument("--schematic", type=Path, action="append")
    parser.add_argument("--region-dir", type=Path, help="Optional fixture overworld region directory")
    parser.add_argument("--world-name", required=True)
    parser.add_argument("--arena-count", type=int, required=True)
    parser.add_argument("--lobby-count", type=int, required=True)
    parser.add_argument("--protocol-jar", type=Path, required=True,
                        help="Official GitHub ProtocolLib 5.4.0 release asset (ProtocolLib.jar)")
    parser.add_argument("--mariadb-tools", type=Path,
                        help="Extracted worker MariaDB tools usr directory for the private DB branch")
    parser.add_argument("--presentation-stage", type=Path, help="Private Stage 7 staged-configs bundle")
    parser.add_argument("--event-plugin-dir", type=Path,
                        help="Read-only event source for the two presentation JARs")
    parser.add_argument("--java-home")
    parser.add_argument("--port", type=int, default=34646)
    parser.add_argument("--startup-timeout", type=int, default=240)
    args = parser.parse_args()
    validate_presentation_flags(parser, args)

    if args.synthetic_fixture:
        if any((args.arenas, args.lobbies, args.schematic, args.region_dir)):
            parser.error("--synthetic-fixture supplies its own YAML, schematic, and generated world")
        if (args.world_name, args.arena_count, args.lobby_count) != ("smoke_world", 1, 1):
            parser.error("--synthetic-fixture requires --world-name smoke_world --arena-count 1 --lobby-count 1")
    elif not all((args.arenas, args.lobbies, args.schematic)):
        parser.error("supply --synthetic-fixture or all of --arenas, --lobbies, and --schematic")

    host = socket.gethostname()
    worker = os.environ.get("PAINTBALL_STAGE6_WORKER_HOST", "ai-worker")
    require(worker and host == worker and os.getuid() != 0,
            "Stage 6 requires the pinned worker hostname and an unprivileged worker account")
    home = Path.home().resolve(strict=True)
    workspace = checked_path(home / "workspace", directory=True)
    workspace_info = workspace.stat()
    require(workspace_info.st_uid == os.getuid() and not workspace_info.st_mode & 0o002,
            f"Expected a worker-owned workspace without other write access: {workspace}")
    donor = checked_path(args.donor, directory=True)
    require(donor == workspace / "zurna-paintball-dev/paper-smoke-1v0accj_",
            "Expected the dedicated worker clean-room donor")
    require(re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_-]{0,63}", args.world_name),
            "Use a simple fixture world name")
    require(args.world_name.lower() not in {"plugins", "versions", "libraries", "cache", "home", "tmp",
                                            "logs", "smoke-schematics", "config", "crash-reports"},
            "World name conflicts with a server directory")
    require(args.arena_count > 0 and args.lobby_count > 0, "Expected counts must both be positive")
    require(30000 <= args.port <= 65535 and args.port not in {34641, MARIADB_PORT},
            "Use a dedicated nonproduction Paper port distinct from the database ports")
    require(10 <= args.startup_timeout <= 600, "Startup timeout must be between 10 and 600 seconds")

    os.umask(0o077)
    base = workspace / "paintball-nightly-stage6"
    base.mkdir(mode=0o700, exist_ok=True)
    private_directory(base)
    lock = os.open(base, os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW)
    try:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
    except BlockingIOError as error:
        raise ValueError("Another Stage 6 run holds the worker directory lock") from error
    run = private_directory(Path(tempfile.mkdtemp(prefix="smoke-", dir=base)))
    report = run / "summary.json"
    print(report, flush=True)
    summary = {
        "worker": host,
        "source_artifact": str(args.jar.absolute()),
        "source_artifact_sha256": None,
        "expected_arenas": args.arena_count,
        "expected_lobbies": args.lobby_count,
        "port": args.port,
        "mariadb": {"status": "not_run"},
        "branches": {name: {"status": "not_run", "glow": glow, "protocollib": protocol}
                     for name, (glow, protocol) in BRANCHES.items()},
    }
    branches = dict(BRANCHES)
    if args.mariadb_tools:
        branches[MARIADB_BRANCH] = (False, False)
        summary["branches"][MARIADB_BRANCH] = {
            "status": "not_run", "glow": False, "protocollib": False,
            "database_checks": schema_checks(""),
        }
        summary["mariadb"]["port"] = MARIADB_PORT
    else:
        summary["mariadb"]["reason"] = "--mariadb-tools omitted"
    presentation = None
    input_hashes = None
    if args.presentation_stage:
        branches[PRESENTATION_BRANCH] = (True, True)
        summary["branches"][PRESENTATION_BRANCH] = {
            "status": "not_run", "glow": True, "protocollib": True,
        }

    def save():
        pending = report.with_suffix(".tmp")
        pending.write_text(json.dumps(summary, indent=2) + "\n", encoding="utf-8")
        pending.replace(report)

    try:
        if args.presentation_stage:
            stage = args.presentation_stage.expanduser().absolute()
            require(stage == workspace / PRESENTATION_STAGE,
                    f"Expected the private Stage 7 bundle at {workspace / PRESENTATION_STAGE}")
            private_directory(stage)
            event_plugins = checked_path(args.event_plugin_dir, directory=True)
            for artifact in (args.jar, args.protocol_jar):
                require(not checked_path(artifact).is_relative_to(event_plugins.parent),
                        "Use separately staged Paintball and ProtocolLib artifacts")
            presentation = (stage, event_plugins)
            input_hashes = presentation_input_hashes([
                *(stage / name for name in PRESENTATION_CONFIGS),
                *(event_plugins / name for name in PRESENTATION_JARS),
                args.jar, args.protocol_jar, donor / "plugins" / PAPI, donor / "plugins" / FAWE,
            ])
        require(args.protocol_jar.name == PROTOCOL_JAR,
                f"--protocol-jar requires the official GitHub ProtocolLib 5.4.0 asset named {PROTOCOL_JAR}")
        release = run / PROTOCOL_JAR
        copy_file(args.protocol_jar, release)
        validate_protocol_release(release)
        java = java_binary(args.java_home)
        summary["java"] = str(java)
        seed = run / "seed"
        summary["source_artifact_sha256"] = prepare(seed, args, donor, base / "fixtures")
        for name, (glow, protocol) in branches.items():
            result = summary["branches"][name]
            result["status"] = "running"
            if name == MARIADB_BRANCH:
                summary["mariadb"]["status"] = "running"
            save()
            print(f"Running {name}", flush=True)
            try:
                if name == MARIADB_BRANCH:
                    database = PrivateMariaDB(run / "db", args.mariadb_tools, summary["mariadb"])
                    try:
                        database.start()
                        run_branch(run / name, seed, java, args, glow, protocol, release, result, database)
                    finally:
                        database.stop()
                    if not summary["mariadb"]["clean_stop"]:
                        raise ValueError(summary["mariadb"]["shutdown_error"])
                else:
                    run_branch(run / name, seed, java, args, glow, protocol, release, result,
                               presentation=presentation if name == PRESENTATION_BRANCH else None)
            except (OSError, ValueError, zipfile.BadZipFile, KeyError) as error:
                result.update(status="failed", error=str(error))
                print(f"{name}: {error}", file=sys.stderr)
            except KeyboardInterrupt:
                result.update(status="interrupted")
                raise
            else:
                result["status"] = "passed"
            finally:
                if name == MARIADB_BRANCH:
                    summary["mariadb"]["status"] = result["status"]
                save()
    except (ValueError, OSError, zipfile.BadZipFile, KeyError) as error:
        summary["setup_error"] = str(error)
        raise
    finally:
        if input_hashes is not None:
            result = summary["branches"][PRESENTATION_BRANCH]
            try:
                unchanged = presentation_input_hashes(input_hashes) == input_hashes
            except (OSError, ValueError):
                unchanged = False
            result["input_hashes_unchanged"] = unchanged
            if not unchanged:
                result.update(status="failed", error="Presentation input hashes changed or became unreadable")
                print(result["error"], file=sys.stderr)
        save()
        os.close(lock)
    return 0 if all(row["status"] == "passed" for row in summary["branches"].values()) else 1


class SmokeVerifierTests(unittest.TestCase):
    args = SimpleNamespace(port=34646, arena_count=1, lobby_count=1)
    startup = (
        "INFO This server is running Paper version git-Paper-499 (MC: 1.20.4)",
        "INFO Starting Minecraft server on 127.0.0.1:34646",
        "INFO [MinecraftPaintball] Enabling MinecraftPaintball v1.3.3",
        "INFO [MinecraftPaintball] Loaded 1 arenas",
        "INFO [MinecraftPaintball] Loaded 1 lobbies",
        "INFO [MinecraftPaintball] Paintball istatistik deposu: local",
        "INFO [MinecraftPaintball] PlaceholderAPI için Paintball alanları eklendi.",
    )
    shutdown = (
        "INFO Stopping server",
        "INFO [MinecraftPaintball] Disabling MinecraftPaintball v1.3.3",
    )
    protocol_start = "INFO [ProtocolLib] Enabling ProtocolLib v5.4.0"
    protocol_stop = "INFO [ProtocolLib] Disabling ProtocolLib v5.4.0"
    formats = ("[09:28:44 {level}]: {message}", "[Server thread/{level}]: {message}")

    def log(self, format_string, *lines):
        return "\n".join(format_string.format(level=level, message=message)
                         for level, message in (line.split(" ", 1) for line in lines)) + "\n"

    def test_successful_branches(self):
        branches = (
            (False, False, (), ()),
            (True, False, (f"WARN [MinecraftPaintball] {GLOW_REQUIRED}",), ()),
            (True, True, (f"INFO [MinecraftPaintball] {GLOW_ACTIVE}",), (self.protocol_stop,)),
        )
        for format_string in self.formats:
            for glow, protocol, extra, shutdown in branches:
                with self.subTest(format=format_string, glow=glow, protocol=protocol):
                    protocol_start = (self.protocol_start,) if protocol else ()
                    log = self.log(format_string, *protocol_start, *self.startup, *extra,
                                   *self.shutdown, *shutdown)
                    self.assertEqual([], [name for name, passed in verify(log, self.args, glow, protocol).items()
                                          if not passed])

    def test_severe_levels(self):
        for format_string in ("[09:29:03 {level}]: {message}", self.formats[1]):
            for level in ("ERROR", "SEVERE", "FATAL"):
                with self.subTest(format=format_string, level=level):
                    log = self.log(format_string, *self.startup, *self.shutdown,
                                   f"{level} java.lang.ClassNotFoundException: "
                                   "net.bytebuddy.dynamic.scaffold.subclass.ConstructorStrategy")
                    self.assertFalse(verify(log, self.args, False, False)["no_severe_errors"])

    def test_early_disable(self):
        for format_string in self.formats:
            with self.subTest(format=format_string):
                stopping, paintball_stop = self.shutdown
                log = self.log(format_string, self.protocol_start, *self.startup,
                               paintball_stop, self.protocol_stop, stopping)
                checks = verify(log, self.args, True, True)
                self.assertFalse(checks["paintball_not_disabled_early"])
                self.assertFalse(checks["protocol_not_disabled_early"])
                self.assertFalse(checks["shutdown_logged"])

    def test_message_text_does_not_supply_a_log_prefix_or_shutdown_marker(self):
        for format_string in self.formats:
            with self.subTest(format=format_string):
                log = self.log(format_string, *self.startup,
                               "INFO Plugin quoted [09:29:03 ERROR]: example",
                               "WARN Stopping server", self.shutdown[1])
                checks = verify(log, self.args, False, False)
                self.assertTrue(checks["no_severe_errors"])
                self.assertFalse(checks["shutdown_logged"])
                self.assertFalse(checks["paintball_not_disabled_early"])

    def test_protocol_release_validation(self):
        with tempfile.TemporaryDirectory() as directory:
            jar = Path(directory).resolve() / PROTOCOL_JAR
            cases = (
                ("5.3.0", False, "must declare version 5.4.0"),
                ("5.4.0", False, "Missing embedded Byte Buddy class"),
                ("5.4.0", True, "SHA-256 differs"),
            )
            for version, include_class, diagnostic in cases:
                with self.subTest(version=version, include_class=include_class):
                    with zipfile.ZipFile(jar, "w") as archive:
                        archive.writestr("plugin.yml", f"name: ProtocolLib\nversion: '{version}'\n")
                        if include_class:
                            archive.writestr(PROTOCOL_BYTE_BUDDY_CLASS, b"test fixture")
                    with self.assertRaisesRegex(ValueError, diagnostic):
                        validate_protocol_release(jar)


class MariaDBVerifierTests(unittest.TestCase):
    def test_identity_requires_private_data_port_and_bind(self):
        data = Path("/private/stage6/data")
        verify_db_identity(f"{data}/\t34647\t127.0.0.1\n", data)
        for output in ("/stage4/data/\t34647\t127.0.0.1", f"{data}/\t34641\t127.0.0.1",
                       f"{data}/\t34647\t0.0.0.0", f"{data}/\t34647\t127.0.0.1\nextra"):
            with self.subTest(output=output), self.assertRaisesRegex(ValueError, "unexpected datadir"):
                verify_db_identity(output, data)

    def test_schema_requires_version_one_and_empty_results(self):
        for output, expected in (
            ("1\t0\n", (True, True)), ("NULL\t0\n", (False, True)), ("2\t0\n", (False, True)),
            ("1\t1\n", (True, False)), ("1\n", (True, False)), ("", (False, False)),
        ):
            with self.subTest(output=output):
                checks = schema_checks(output)
                self.assertEqual(expected, (checks["schema_version_1"], checks["round_results_readable_and_empty"]))

    def test_mariadb_backend_requires_its_own_log_message(self):
        local = "[Server thread/INFO]: [MinecraftPaintball] Paintball istatistik deposu: local\n"
        mariadb = local.replace("local", "mariadb")
        for log, expected in ((mariadb, True), (local, False), (local + mariadb, False)):
            with self.subTest(log=log):
                checks = verify(log, SmokeVerifierTests.args, False, False, "mariadb")
                self.assertEqual(expected, checks["mariadb_backend"])


class PresentationVerifierTests(unittest.TestCase):
    def test_presentation_requires_completion_and_rejects_tab_errors_and_early_disable(self):
        startup = (
            "[TAB] Enabling TAB v6.1.0", "[TAB] Enabled in 90ms",
            "[msnChat] Enabling msnChat v1.0.0-SNAPSHOT",
            "[msnChat] PlaceholderAPI entegrasyonu aktif edildi!",
            "[msnChat] msnChat has been enabled successfully! Folia-supported.",
            "[PlaceholderAPI] Enabling PlaceholderAPI v2.12.3",
            "[ProtocolLib] Enabling ProtocolLib v5.4.0",
            "[FastAsyncWorldEdit] Enabling FastAsyncWorldEdit v2.9.2",
            f"[{PLUGIN}] Enabling {PLUGIN} v1.3.3",
            f"[{PLUGIN}] PlaceholderAPI için Paintball alanları eklendi.",
        )
        ready = '[12:00:01 INFO]: Done (1.000s)! For help, type "help"\n'
        log = "".join(f"[12:00:00 INFO]: {message}\n" for message in startup) + ready
        self.assertTrue(all(verify_presentation(log).values()))
        self.assertFalse(verify_presentation(log.replace(startup[1], ""))["tab_enable_completed"])
        self.assertFalse(verify_presentation(log.replace(startup[3], ""))["msnchat_papi_active"])
        log += "[12:00:02 WARN]: [TAB] Did not enable due to a broken configuration file.\n"
        log += "[12:00:03 INFO]: [msnChat] Disabling msnChat v1.0.0-SNAPSHOT\n"
        log += "[12:00:04 INFO]: Stopping server\n"
        checks = verify_presentation(log)
        self.assertFalse(checks["tab_no_config_parse_errors"])
        self.assertFalse(checks["msnChat_not_disabled_early"])

    def test_optional_flags_must_be_paired_and_pin_event_source(self):
        from contextlib import redirect_stderr

        parser = argparse.ArgumentParser()
        stage = Path("/private/staged-configs")
        for bundle, plugins, valid in (
            (None, None, True), (stage, EVENT_PLUGIN_DIR, True),
            (stage, None, False), (None, EVENT_PLUGIN_DIR, False),
            (stage, Path("/different/plugins"), False),
        ):
            with self.subTest(bundle=bundle, plugins=plugins):
                args = SimpleNamespace(presentation_stage=bundle, event_plugin_dir=plugins)
                if valid:
                    validate_presentation_flags(parser, args)
                else:
                    with redirect_stderr(io.StringIO()), self.assertRaises(SystemExit) as error:
                        validate_presentation_flags(parser, args)
                    self.assertEqual(error.exception.code, 2)

    def test_presentation_stages_only_isolated_config_and_pinned_jars(self):
        from ruamel.yaml import YAML

        yaml = YAML(typ="safe")
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            stage, event, seed = (root / name for name in ("stage", "event", "seed"))
            event.mkdir()
            for name, (plugin, version, api) in PRESENTATION_JARS.items():
                with zipfile.ZipFile(event / name, "w") as archive:
                    archive.writestr("plugin.yml", f"name: {plugin}\nversion: '{version}'\n"
                                     + (f"api-version: '{api}'\n" if api else ""))
            (event / "extra.jar").touch()
            configs = {
                "Paintball/config.yml": (
                    "presentation: {teammate-glow: true, bukkit-sidebar: false, external-chat: true}\n"
                    "persistence: {backend: mariadb, password: test-secret}\n"
                    "schematics-folder: /event/schematics\n"
                ),
                "TAB/config.yml": (
                    "mysql: {enabled: true, password: test-secret}\n"
                    "proxy-support: {enabled: true, redis: {url: 'redis://test-secret@example'}}\n"
                    "enable-mysql: true\n"
                    "global-playerlist: {enabled: true, servers: [event]}\n"
                    "scoreboard: {enabled: true}\n"
                ),
                "TAB/groups.yml": "_DEFAULT_: {tabprefix: '%paintball_list_prefix%'}\n",
                "TAB/users.yml": "",
                "TAB/animations.yml": "logo: {change-interval: 250, texts: ['Example']}\n",
                "msnChat/config.yml": "format: '<papi:paintball_chat_context> <message>'\n"
                                      "database: {password: test-secret}\n",
            }
            for name, content in configs.items():
                path = stage / name
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text(content)
            (stage / "TAB/playerdata.yml").touch()
            (seed / "plugins" / PLUGIN).mkdir(parents=True)
            arena = seed / "plugins" / PLUGIN / "arenas.yml"
            arena.write_text("fixture")
            inputs = presentation_input_hashes([
                *(stage / name for name in configs), *(event / name for name in PRESENTATION_JARS),
                arena,
            ])
            server = root / "server"
            shutil.copytree(seed, server)
            stage_presentation(server, stage, event)
            plugins = server / "plugins"
            expected = (set(configs) - {"Paintball/config.yml"}
                        | {f"{PLUGIN}/config.yml", f"{PLUGIN}/arenas.yml", *PRESENTATION_JARS})
            self.assertEqual({str(path.relative_to(plugins)) for path in plugins.rglob("*")
                              if path.is_file()}, expected)
            tab = yaml.load(plugins / "TAB/config.yml")
            for key in ("mysql", "proxy-support", "global-playerlist"):
                self.assertEqual(tab[key], {"enabled": False})
            self.assertIs(tab["enable-mysql"], False)
            self.assertEqual(tab["scoreboard"], {"enabled": True})
            paintball = yaml.load(plugins / PLUGIN / "config.yml")
            self.assertEqual(paintball["persistence"], {"backend": "local"})
            self.assertEqual(paintball["schematics-folder"], "smoke-schematics")
            self.assertIs(paintball["presentation"]["external-chat"], True)
            self.assertEqual(yaml.load(plugins / "msnChat/config.yml"),
                             {"format": "<papi:paintball_chat_context> <message>"})
            self.assertEqual(presentation_input_hashes(inputs), inputs)


if __name__ == "__main__":
    def interrupt(_signal, _frame):
        raise KeyboardInterrupt

    signal.signal(signal.SIGTERM, interrupt)
    try:
        sys.exit(main())
    except (ValueError, OSError, zipfile.BadZipFile, KeyError) as error:
        sys.exit(f"Stage 6: {error}")
    except KeyboardInterrupt:
        sys.exit(130)
