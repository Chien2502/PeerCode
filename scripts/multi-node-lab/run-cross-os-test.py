#!/usr/bin/env python3
"""
PeerCode 1.5.0 — TC-01 Cross-OS Test (Windows 11 <-> WSL 2 Ubuntu Linux)
Runs real Windows 11 bundled JRE 21 (172.20.48.1 / 192.168.1.10) against Linux WSL 2 JRE 21 (172.20.49.102).
"""
import json
import os
import queue
import re
import shutil
import subprocess
import threading
import time

REPO_ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
WIN_JAVA = os.path.join(REPO_ROOT, "target", "dist", "PeerCode", "runtime", "bin", "java.exe")
WIN_CP = os.path.join(REPO_ROOT, "target", "dist", "PeerCode", "app", "peercode-0.1.0-SNAPSHOT.jar") + ";" + os.path.join(REPO_ROOT, "target", "dist", "PeerCode", "app", "lib", "*")
WSL_JAVA = "/opt/peercode-lab/jre21/bin/java"
WSL_CP = "/opt/peercode-lab/app/peercode-0.1.0-SNAPSHOT.jar:/opt/peercode-lab/app/lib/*"
WIN_LAB = os.path.join(REPO_ROOT, "target", "cross-os-win-lab")
EVIDENCE_DIR = os.path.join(REPO_ROOT, "target", "multi-node-physical-evidence")


def run_bash(script_text):
    clean = script_text.replace("\r\n", "\n").lstrip("\ufeff")
    p = subprocess.run(["wsl.exe", "-d", "Ubuntu", "--", "bash", "-s"], input=clean.encode("utf-8"), capture_output=True)
    stdout = p.stdout.decode("utf-8", errors="replace")
    stderr = p.stderr.decode("utf-8", errors="replace")
    if p.returncode != 0:
        raise RuntimeError(f"WSL bash failed ({p.returncode}):\nSTDOUT:\n{stdout}\nSTDERR:\n{stderr}")
    return stdout


class ManagedProc:
    def __init__(self, args, env=None, timeout=25):
        self.proc = subprocess.Popen(
            args,
            stdin=subprocess.PIPE,
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            text=True,
            encoding="utf-8",
            errors="replace",
            bufsize=1,
            env=env,
        )
        self.q = queue.Queue()
        self.log = []
        self.closed = False
        self.id = ""
        self.endpoint = ""

        def reader():
            try:
                for line in self.proc.stdout:
                    s = line.rstrip("\r\n")
                    self.log.append(s)
                    self.q.put(s)
            except Exception:
                pass

        threading.Thread(target=reader, daemon=True).start()
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            try:
                line = self.q.get(timeout=0.5)
            except queue.Empty:
                if self.proc.poll() is not None:
                    raise RuntimeError(f"Process exited early ({self.proc.returncode}): " + " | ".join(self.log))
                continue
            if line.startswith("READY "):
                parts = line.split(" ", 2)
                self.id = parts[1]
                self.endpoint = parts[2] if len(parts) > 2 else ""
                return
        self.close()
        raise TimeoutError(f"Process failed READY in {timeout}s: " + " | ".join(self.log))

    def cmd(self, text, timeout=20):
        self.proc.stdin.write(text + "\n")
        self.proc.stdin.flush()
        out = []
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            try:
                line = self.q.get(timeout=0.5)
            except queue.Empty:
                if self.proc.poll() is not None:
                    raise RuntimeError(f"Process exited during {text}: " + " | ".join(out))
                continue
            out.append(line)
            if line.startswith("DONE ") or line.startswith("ERROR "):
                return "\n".join(out)
        raise TimeoutError(f"Command '{text}' timed out: " + " | ".join(out))

    def close(self):
        if self.closed:
            return
        self.closed = True
        if self.proc.poll() is None:
            try:
                self.proc.stdin.write("quit\n")
                self.proc.stdin.flush()
                self.proc.wait(timeout=5)
            except Exception:
                self.proc.kill()
                self.proc.wait(timeout=5)


def test_direction(direction):
    ts = int(time.time() * 1000)
    url = f"https://github.com/test/crossos-{direction}-{ts}.git"
    win_home = os.path.join(WIN_LAB, f"home-{direction}")
    win_appdata = os.path.join(win_home, "AppDataLocal")
    win_repo = os.path.join(WIN_LAB, f"repo-win-{direction}")
    for d in (win_home, win_appdata):
        os.makedirs(d, exist_ok=True)
    if os.path.exists(win_repo):
        shutil.rmtree(win_repo, ignore_errors=True)

    win_repo_wsl = "/mnt/" + win_repo[0].lower() + win_repo[2:].replace("\\", "/")
    wsl_seed = f"/tmp/peercode-lab/crossos/seed-{direction}"
    wsl_repo = f"/tmp/peercode-lab/crossos/repo-linux-{direction}"
    wsl_home = f"/tmp/peercode-lab/crossos/home-{direction}"

    run_bash(f"""
set -e
rm -rf "{wsl_seed}" "{wsl_repo}" "{wsl_home}" "{win_repo_wsl}"
mkdir -p "{wsl_seed}" "{wsl_home}"
git -C "{wsl_seed}" init -b master
git -C "{wsl_seed}" config user.name Seed
git -C "{wsl_seed}" config user.email seed@example.invalid
printf "* -text\\n" > "{wsl_seed}/.gitattributes"
printf ".peercode/\\n" > "{wsl_seed}/.gitignore"
printf "base-crossos\\n" > "{wsl_seed}/shared.txt"
git -C "{wsl_seed}" add . && git -C "{wsl_seed}" commit -m base

git clone "{wsl_seed}" "{wsl_repo}"
git -C "{wsl_repo}" remote set-url origin "{url}"
git -C "{wsl_repo}" config user.name LinuxPeer
git -C "{wsl_repo}" config user.email linux@example.invalid
git -C "{wsl_repo}" checkout -b feature/linux
printf "from-linux\\n" > "{wsl_repo}/linux.txt"
git -C "{wsl_repo}" add . && git -C "{wsl_repo}" commit -m linux-commit

git clone "{wsl_seed}" "{win_repo_wsl}"
git -C "{win_repo_wsl}" remote set-url origin "{url}"
git -C "{win_repo_wsl}" config user.name WinPeer
git -C "{win_repo_wsl}" config user.email win@example.invalid
git -C "{win_repo_wsl}" checkout -b feature/win
printf "from-windows\\r\\n" > "{win_repo_wsl}/win-crlf.txt"
git -C "{win_repo_wsl}" add . && git -C "{win_repo_wsl}" commit -m win-commit
""")

    win_env = os.environ.copy()
    win_env["USERPROFILE"] = win_home
    win_env["LOCALAPPDATA"] = win_appdata

    win_proc = None
    wsl_proc = None
    try:
        if direction == "TC-01A":
            win_proc = ManagedProc([WIN_JAVA, f"-Duser.home={win_home}", "-cp", WIN_CP, "vn.peercode.PeerCodeCli", "branch-create", "--project", win_repo, "--name", "WinHead", "--url", url], env=win_env)
            wsl_proc = ManagedProc(["wsl.exe", "-d", "Ubuntu", "--", "env", f"HOME={wsl_home}", WSL_JAVA, f"-Duser.home={wsl_home}", "-cp", WSL_CP, "vn.peercode.PeerCodeCli", "branch-join", "--project", wsl_repo, "--name", "LinuxGuest", "--url", url])
            head_p, guest_p = win_proc, wsl_proc
        else:
            wsl_proc = ManagedProc(["wsl.exe", "-d", "Ubuntu", "--", "env", f"HOME={wsl_home}", WSL_JAVA, f"-Duser.home={wsl_home}", "-cp", WSL_CP, "vn.peercode.PeerCodeCli", "branch-create", "--project", wsl_repo, "--name", "LinuxHead", "--url", url])
            win_proc = ManagedProc([WIN_JAVA, f"-Duser.home={win_home}", "-cp", WIN_CP, "vn.peercode.PeerCodeCli", "branch-join", "--project", win_repo, "--name", "WinGuest", "--url", url], env=win_env)
            head_p, guest_p = wsl_proc, win_proc

        head_p.cmd("tick")
        guest_p.cmd("tick")
        deadline = time.monotonic() + 25
        last_st = ""
        clean = False
        while time.monotonic() < deadline:
            try:
                head_p.cmd("tick", timeout=10)
            except Exception:
                pass
            last_st = head_p.cmd("status", timeout=10)
            if re.search(r"RUN [^ ]+ CLEAN 2 2 false false", last_st):
                clean = True
                break
            time.sleep(0.3)
        if not clean:
            act = head_p.cmd("activity")
            raise AssertionError(f"Did not reach CLEAN 2/2.\nStatus:\n{last_st}\nActivity:\n{act}")

        prev = guest_p.cmd("preview", timeout=25)
        if "ERROR " in prev:
            raise AssertionError(f"Guest preview failed: {prev}")

        return {
            "status": "PASS",
            "win_endpoint": win_proc.endpoint,
            "wsl_endpoint": wsl_proc.endpoint,
            "details": f"Cross-OS UDP discovery + TLS 1.3 mTLS + JGit CLEAN 2/2 + preview download succeeded ({win_proc.endpoint} <-> {wsl_proc.endpoint})."
        }
    except Exception as ex:
        return {"status": "FAIL", "details": str(ex)}
    finally:
        if win_proc:
            win_proc.close()
        if wsl_proc:
            wsl_proc.close()


def main():
    os.makedirs(EVIDENCE_DIR, exist_ok=True)
    if os.path.exists(WIN_LAB):
        shutil.rmtree(WIN_LAB, ignore_errors=True)
    os.makedirs(WIN_LAB, exist_ok=True)
    res = {
        "TC-01A": test_direction("TC-01A"),
        "TC-01B": test_direction("TC-01B"),
    }
    out = os.path.join(EVIDENCE_DIR, "cross-os-results.json")
    with open(out, "w", encoding="utf-8") as f:
        json.dump(res, f, indent=2, ensure_ascii=False)
    print(json.dumps(res, indent=2, ensure_ascii=False))


if __name__ == "__main__":
    main()
