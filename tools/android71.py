"""Boot and control only the project Android 7.1 ARM guest."""
import argparse
import json
import os
from pathlib import Path
import socket
import subprocess
import sys
import time

PROJECT = Path(__file__).resolve().parents[1]
ROOT = PROJECT / "runtime" / "android71"
SDK = ROOT / "sdk"
PROFILE = ROOT / "profile"
AVD_HOME = ROOT / "avds"
NAME = "MonsterLife71"
ENGINE = "qemu2"
PROFILE_NAME = "qemu2"
PROFILES = {
    "qemu2": ("qemu2", "MonsterLife71"),
    "classic": ("classic", "MonsterLife71Classic"),
    "classic-expanded": ("classic", "MonsterLife71Expanded"),
}
SELECTION = ROOT / "active-engine.txt"
PORT = 5582
ADB_PORT = 5087
SERIAL = "emulator-%d" % PORT
ADB = SDK / "platform-tools" / "adb.exe"
EMU = SDK / "emulator" / "emulator.exe"
HIDDEN = getattr(subprocess, "CREATE_NO_WINDOW", 0)
LOGS = ROOT / "logs"
INI = """AvdId=MonsterLife71
avd.ini.displayname=Monster Life - Android 7.1 ARM
abi.type=armeabi-v7a
hw.cpu.arch=arm
hw.cpu.model=cortex-a8
hw.cpu.ncore=1
hw.ramSize=1536
hw.device.name=Generic ARMv7 phone
hw.lcd.width=540
hw.lcd.height=960
hw.lcd.density=240
hw.keyboard=yes
hw.dPad=no
hw.gpu.enabled=yes
hw.gpu.mode=swiftshader_indirect
hw.audioInput=no
hw.audioOutput=yes
hw.camera.back=none
hw.camera.front=none
hw.sdCard=no
disk.dataPartition.size=2560M
vm.heapSize=192
image.sysdir.1=system-images/android-25/google_apis/armeabi-v7a/
tag.id=google_apis
tag.display=Google APIs
showDeviceFrame=no
PlayStore.enabled=false
"""


def environment():
    values = os.environ.copy()
    for key in ("ADB_SERVER_SOCKET", "ANDROID_ADB_SERVER_ADDRESS", "ANDROID_SERIAL", "ANDROID_PRODUCT_OUT", "ANDROID_BUILD_TOP"):
        values.pop(key, None)
    values.update({
        "ANDROID_SDK_HOME": str(PROFILE),
        "ANDROID_USER_HOME": str(PROFILE / ".android"), "ANDROID_EMULATOR_HOME": str(PROFILE / ".android"),
        "ANDROID_AVD_HOME": str(AVD_HOME), "ANDROID_SDK_ROOT": str(SDK), "ANDROID_HOME": str(SDK),
        "ANDROID_ADB_SERVER_PORT": str(ADB_PORT), "ADB_LOCAL_TRANSPORT_MAX_PORT": "1",
        "ADB_MDNS": "0", "ADB_MDNS_AUTO_CONNECT": "0",
        "ADB_VENDOR_KEYS": str(PROFILE / ".android" / "adbkey"),
        "ANDROID_ADB_LOG_PATH": str(LOGS / "adb.log"),
        "ANDROID_EMULATOR_USE_SYSTEM_LIBS": "0",
    })
    return values


def adb(args, specific=True, check=True, timeout=15):
    command = [str(ADB), "-P", str(ADB_PORT)] + (["-s", SERIAL] if specific else []) + list(args)
    return subprocess.run(command, env=environment(), capture_output=True, timeout=timeout,
                          creationflags=HIDDEN, check=check)


def init_avd():
    if not ADB.is_file() or not EMU.is_file() or not (SDK / "system-images/android-25/google_apis/armeabi-v7a/system.img").is_file():
        raise RuntimeError("Install the pinned packages first: python tools/setup_android71.py")
    (SDK / "platforms").mkdir(exist_ok=True)
    directory = AVD_HOME / (NAME + ".avd")
    if PROFILE_NAME == "classic-expanded" and not (directory / "storage-growth.json").is_file():
        raise RuntimeError("Create the expanded AVD from the stopped Classic guest with tools/expand_android71.py first.")
    for p in (PROFILE / ".android", directory, LOGS):
        p.mkdir(parents=True, exist_ok=True)
    # The descriptor path changes if the whole project moves to another drive.
    (AVD_HOME / (NAME + ".ini")).write_text("avd.ini.encoding=UTF-8\npath=" + str(directory) +
                                           "\ntarget=android-25\n", encoding="utf-8")
    config = directory / "config.ini"
    if not config.is_file():
        ini = INI.replace("AvdId=MonsterLife71", "AvdId=" + NAME)
        if ENGINE == "classic":
            ini = ini.replace("hw.ramSize=1536", "hw.ramSize=768")
        config.write_text(ini, encoding="utf-8")
    else:
        # Keep existing display/storage preferences when updating the test AVD.
        lines = config.read_text(encoding="utf-8").splitlines()
        kept = [line for line in lines if line.split("=", 1)[0].strip() not in ("hw.audioInput", "hw.audioOutput")]
        config.write_text("\n".join(kept + ["hw.audioInput=no", "hw.audioOutput=yes"]) + "\n", encoding="utf-8")


def listening(port):
    with socket.socket() as sock:
        sock.settimeout(0.3)
        return sock.connect_ex(("127.0.0.1", port)) == 0


def check_server_owner():
    report = adb(["server-status"], specific=False).stdout.decode("utf-8", "replace")
    prefix = "executable_absolute_path: "
    for line in report.splitlines():
        if line.startswith(prefix) and Path(json.loads(line[len(prefix):])) == ADB:
            return
    raise RuntimeError("The dedicated ADB port is occupied by a different server.")


def check_guest():
    if not listening(ADB_PORT):
        raise RuntimeError("The project guest is stopped.")
    check_server_owner()
    reply = adb(["emu", "avd", "name"]).stdout.decode("utf-8", "replace")
    if not reply.splitlines() or reply.splitlines()[0].strip() != NAME:
        raise RuntimeError("The selected port does not belong to the project AVD.")


def start(headless):
    if listening(PORT) or listening(PORT + 1):
        raise RuntimeError("The project console/ADB guest port is occupied. Check status before relaunching.")
    init_avd()
    if listening(ADB_PORT):
        check_server_owner()
    else:
        adb(["--one-device", SERIAL, "start-server"], specific=False)
    args = [str(EMU), "-avd", NAME, "-port", str(PORT), "-engine", ENGINE,
            "-accel", "off", "-gpu", "swiftshader_indirect", "-no-snapshot", "-no-boot-anim",
            "-netdelay", "none", "-netspeed", "full", "-show-kernel"]
    if headless:
        args.append("-no-window")
    SELECTION.write_text(PROFILE_NAME, encoding="ascii")
    with (LOGS / "boot.log").open("wb") as log:
        proc = subprocess.Popen(args, cwd=str(ROOT), env=environment(), stdin=subprocess.DEVNULL,
                                stdout=log, stderr=log, creationflags=HIDDEN)
    print("Emulator launcher PID %d. Waiting for isolated guest %s." % (proc.pid, SERIAL), flush=True)
    limit = time.monotonic() + 900
    guarded = False
    while time.monotonic() < limit:
        if proc.poll() is not None and not listening(PORT):
            raise RuntimeError("Emulator closed before boot completed; see " + str(LOGS / "boot.log"))
        try:
            if not guarded:
                guard = adb(["shell", GUARD], check=False, timeout=10)
                guarded = guard.returncode == 0
            result = adb(["shell", "getprop", "sys.boot_completed"], check=False, timeout=10)
        except subprocess.TimeoutExpired:
            if proc.poll() not in (None, 0):
                raise RuntimeError("Emulator exited; see " + str(LOGS / "boot.log"))
            time.sleep(2)
            continue
        if result.stdout.strip() == b"1":
            break
        if proc.poll() not in (None, 0):
            raise RuntimeError("Emulator exited; see " + str(LOGS / "boot.log"))
        time.sleep(4)
    else:
        raise TimeoutError("Guest did not complete boot within 15 minutes. See " + str(LOGS / "boot.log"))
    set_offline()
    print("Boot complete; guest offline. ADB server %d, serial %s." % (ADB_PORT, SERIAL), flush=True)


def shell(*args):
    return adb(["shell"] + list(args), timeout=90).stdout.decode("utf-8", "replace").strip()


# These commands run inside the pinned Android SDK userdebug image only.
# ADB's emulator transport remains usable while every guest IP packet is denied.
GUARD = """
for tool in iptables ip6tables; do
    su 0 "$tool" -S OUTPUT 1 | grep -q -- '-A OUTPUT ! -o lo -j REJECT' ||
        su 0 "$tool" -I OUTPUT 1 ! -o lo -j REJECT || exit 1
done
"""


def set_offline():
    shell(GUARD)
    if shell("settings", "get", "global", "airplane_mode_on") != "1":
        shell("settings", "put", "global", "airplane_mode_on", "1")
        # The guest can stall ordered broadcasts while starting receivers. Network
        # isolation is enforced and checked independently below.
        try:
            adb(["shell", "su", "0", "am", "broadcast", "--user", "0", "-a",
                 "android.intent.action.AIRPLANE_MODE", "--ez", "state", "true"], check=False, timeout=8)
        except subprocess.TimeoutExpired:
            pass
    # Legacy images can kill the Java svc command under first-boot memory
    # pressure. Lowering links and verifying both firewall chains is decisive.
    for service in ("wifi", "data"):
        try:
            adb(["shell", "svc", service, "disable"], check=False, timeout=8)
        except subprocess.TimeoutExpired:
            pass
    # Classic Ethernet can reacquire a default IPv6 route from router
    # advertisements after a link is lowered. Disable IPv6 on guest uplinks.
    shell("""su 0 sh -c 'for p in /proc/sys/net/ipv6/conf/*; do
        case "$p" in */lo) continue;; esac
        [ ! -f "$p/accept_ra" ] || echo 0 > "$p/accept_ra"
        [ ! -f "$p/disable_ipv6" ] || echo 1 > "$p/disable_ipv6"
    done'""")
    shell('for iface in $(ls /sys/class/net); do [ "$iface" = lo ] || su 0 ip link set "$iface" down || exit 1; done')
    for _ in range(12):
        status = guest_status()
        if (status["airplane"] == "1" and not status["default_routes"]
                and status["ipv4_reject"] and status["ipv6_reject"]):
            (LOGS / "guest-status.json").write_text(json.dumps(status, indent=2), encoding="utf-8")
            return
        time.sleep(1)
    raise RuntimeError("Offline state could not be verified: " + str(status))


def guest_status():
    data = shell("""
        echo boot=$(getprop sys.boot_completed)
        echo android=$(getprop ro.build.version.release)
        echo sdk=$(getprop ro.build.version.sdk)
        echo abi=$(getprop ro.product.cpu.abilist)
        echo airplane=$(settings get global airplane_mode_on)
        echo rule4=$(su 0 iptables -S OUTPUT 1)
        echo rule6=$(su 0 ip6tables -S OUTPUT 1)
        ip route show table all
        ip -6 route show table all
    """).splitlines()
    keys = dict(line.split("=", 1) for line in data if "=" in line)
    status = {k: keys.get(k, "") for k in ("boot", "android", "sdk", "abi", "airplane")}
    rule = "-A OUTPUT ! -o lo -j REJECT"
    status.update(serial=SERIAL, adb_server_port=ADB_PORT,
                  ipv4_reject=keys.get("rule4", "").startswith(rule),
                  ipv6_reject=keys.get("rule6", "").startswith(rule),
                  default_routes=[s for s in data if s.startswith("default ")])
    return status


def main():
    global ENGINE, NAME, PROFILE_NAME
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("action", choices=["start", "status", "offline", "stop", "adb"])
    p.add_argument("--headless", action="store_true")
    p.add_argument("--engine", choices=["qemu2", "classic"])
    p.add_argument("--profile", choices=list(PROFILES))
    argv = sys.argv[1:]
    if "adb" in argv:
        boundary = argv.index("adb") + 1
        args = p.parse_args(argv[:boundary])
        rest = argv[boundary:]
    else:
        args, rest = p.parse_known_args(argv)
    if args.profile and args.engine:
        p.error("choose either --profile or --engine")
    PROFILE_NAME = args.profile or args.engine or (SELECTION.read_text(encoding="ascii").strip() if SELECTION.exists() else "classic")
    if PROFILE_NAME not in PROFILES:
        raise ValueError("Invalid project AVD profile selection")
    ENGINE, NAME = PROFILES[PROFILE_NAME]
    if args.action != "adb" and rest:
        p.error("unexpected additional arguments")
    if args.action != "start":
        check_guest()
    if args.action == "start":
        start(args.headless)
    elif args.action == "status":
        print(json.dumps(guest_status(), indent=2))
    elif args.action == "offline":
        set_offline()
    elif args.action == "stop":
        adb(["emu", "kill"])
    else:
        # Preserve binary output from exec-out, including screencap PNGs.
        result = adb(rest, check=False, timeout=900 if rest and rest[0] in ("install", "install-multiple") else 180)
        sys.stdout.buffer.write(result.stdout)
        sys.stderr.buffer.write(result.stderr)
        return result.returncode


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (OSError, ValueError, RuntimeError, subprocess.SubprocessError) as error:
        print(str(error), file=sys.stderr)
        sys.exit(1)
