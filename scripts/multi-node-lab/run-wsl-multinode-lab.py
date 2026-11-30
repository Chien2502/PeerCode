#!/usr/bin/env python3
"""
PeerCode 1.5.0 — Multi-Node Physical/Network Scenario Lab in WSL 2
Creates 4 isolated Linux network namespaces connected via real L2 bridge (pcbr0)
and executes TC-02 through TC-10 against the real compiled PeerCode 1.5.0 JAR.
"""
import hashlib
import json
import os
import queue
import re
import shutil
import subprocess
import sys
import threading
import time

JAVA = "/opt/peercode-lab/jre21/bin/java"
CP = "/opt/peercode-lab/app/peercode-0.1.0-SNAPSHOT.jar:/opt/peercode-lab/app/lib/*"
RUN_BASE = "/tmp/peercode-lab/run"
EVIDENCE_DIR = "/mnt/d/Users/BT/N3_K1/DACS4/PeerCode/target/multi-node-physical-evidence"

NODES = [
    ("a", "10.42.0.11"),
    ("b", "10.42.0.12"),
    ("c", "10.42.0.13"),
    ("d", "10.42.0.14"),
]


def sh(cmd, check=True, capture=True):
    return subprocess.run(cmd, shell=True, check=check, text=True,
                          stdout=subprocess.PIPE if capture else None,
                          stderr=subprocess.STDOUT if capture else None)


def ns_cmd(node, cmd, check=True):
    return sh(f"ip netns exec pc-node-{node} {cmd}", check=check)


def setup_network():
    cleanup_network()
    sh("ip link add pcbr0 type bridge")
    sh("ip link set pcbr0 up")
    for name, ip in NODES:
        ns = f"pc-node-{name}"
        host_if = f"veth-{name}-br"
        peer_if = f"veth-{name}-ns"
        sh(f"ip netns add {ns}")
        sh(f"ip link add {host_if} type veth peer name {peer_if}")
        sh(f"ip link set {host_if} master pcbr0")
        sh(f"ip link set {host_if} up")
        sh(f"ip link set {peer_if} netns {ns}")
        ns_cmd(name, "ip link set lo up")
        ns_cmd(name, f"ip link set {peer_if} name eth0")
        ns_cmd(name, "ip link set eth0 multicast on")
        ns_cmd(name, f"ip addr add {ip}/24 brd 10.42.0.255 dev eth0")
        ns_cmd(name, "ip link set eth0 up")
        ns_cmd(name, "ip route add 224.0.0.0/4 dev eth0")
    # Verify bridge forwarding is ready
    ns_cmd("a", "ping -c 1 -W 1 10.42.0.14")


def cleanup_network():
    for name, _ in NODES:
        sh(f"ip netns del pc-node-{name} 2>/dev/null || true", check=False)
        sh(f"ip link del veth-{name}-br 2>/dev/null || true", check=False)
    sh("ip link set pcbr0 down 2>/dev/null || true", check=False)
    sh("ip link del pcbr0 2>/dev/null || true", check=False)


def reset_firewalls_and_tc():
    for name, ip in NODES:
        ns_cmd(name, "iptables -F 2>/dev/null || true", check=False)
        ns_cmd(name, "tc qdisc del dev eth0 root 2>/dev/null || true", check=False)
        ns_cmd(name, "ip link set eth0 up 2>/dev/null || true", check=False)
        ns_cmd(name, f"ip addr replace {ip}/24 brd 10.42.0.255 dev eth0 2>/dev/null || true", check=False)
        ns_cmd(name, "ip route replace 224.0.0.0/4 dev eth0 2>/dev/null || true", check=False)


def init_repos(base_dir, url, count=4, base_content="base\n"):
    if os.path.exists(base_dir):
        shutil.rmtree(base_dir, ignore_errors=True)
    os.makedirs(base_dir, exist_ok=True)
    seed = os.path.join(base_dir, "seed")
    os.makedirs(seed)
    sh(f'git -C "{seed}" init -b master')
    sh(f'git -C "{seed}" config user.name Test')
    sh(f'git -C "{seed}" config user.email test@example.invalid')
    with open(os.path.join(seed, ".gitattributes"), "w") as f:
        f.write("* -text\n")
    with open(os.path.join(seed, ".gitignore"), "w") as f:
        f.write(".peercode/\n")
    with open(os.path.join(seed, "shared.txt"), "w") as f:
        f.write(base_content)
    sh(f'git -C "{seed}" add . && git -C "{seed}" commit -m base')
    base_commit = sh(f'git -C "{seed}" rev-parse HEAD').stdout.strip()

    roots = {}
    initial_heads = {}
    for idx in range(count):
        name, _ = NODES[idx]
        repo = os.path.join(base_dir, f"repo-{name}")
        sh(f'git clone "{seed}" "{repo}"')
        sh(f'git -C "{repo}" remote set-url origin "{url}"')
        sh(f'git -C "{repo}" config user.name "Peer-{name.upper()}"')
        sh(f'git -C "{repo}" config user.email "peer-{name}@example.invalid"')
        sh(f'git -C "{repo}" checkout -b feature/{name} "{base_commit}"')
        with open(os.path.join(repo, f"committed-{name}.txt"), "w") as f:
            f.write(f"committed {name}\n")
        sh(f'git -C "{repo}" add . && git -C "{repo}" commit -m "feature {name}"')
        initial_heads[name] = sh(f'git -C "{repo}" rev-parse HEAD').stdout.strip()
        roots[name] = repo
    return roots, initial_heads


class PeerNodeProc:
    def __init__(self, node, mode, project, name, url, failover_ms=3000, extra_args=None, timeout=30):
        self.node = node
        self.home = os.path.join(RUN_BASE, f"home-{node}")
        os.makedirs(self.home, exist_ok=True)
        env = os.environ.copy()
        env["HOME"] = self.home
        env["USERPROFILE"] = self.home
        cmd = [
            "ip", "netns", "exec", f"pc-node-{node}",
            JAVA,
            f"-Duser.home={self.home}",
            f"-Dpeercode.failover.timeoutMs={failover_ms}",
            "-cp", CP,
            "vn.peercode.PeerCodeCli",
            mode,
            "--project", project,
            "--name", name,
        ]
        if url:
            cmd += ["--url", url]
        if extra_args:
            cmd += extra_args
        self.proc = subprocess.Popen(
            cmd,
            stdin=subprocess.PIPE,
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            text=True,
            bufsize=1,
            env=env,
        )
        self.lines = queue.Queue()
        self.history_lines = []
        self.closed = False
        self.id = ""
        self.endpoint = ""

        def reader():
            try:
                for line in self.proc.stdout:
                    s = line.rstrip("\r\n")
                    self.history_lines.append(s)
                    self.lines.put(s)
            except Exception:
                pass

        threading.Thread(target=reader, daemon=True).start()
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            try:
                line = self.lines.get(timeout=0.5)
            except queue.Empty:
                if self.proc.poll() is not None:
                    raise RuntimeError(f"Node {node} exited early ({self.proc.returncode}): " + "\n".join(self.history_lines))
                continue
            if line.startswith("READY "):
                parts = line.split(" ", 2)
                self.id = parts[1]
                self.endpoint = parts[2] if len(parts) > 2 else ""
                return
        self.kill()
        raise TimeoutError(f"Node {node} did not become READY within {timeout}s:\n" + "\n".join(self.history_lines))

    def cmd(self, text, timeout=25):
        if self.proc.poll() is not None:
            raise RuntimeError(f"Node {self.node} not alive")
        while True:
            try:
                self.lines.get_nowait()
            except queue.Empty:
                break
        cmd_name = text.split(" ", 1)[0]
        self.proc.stdin.write(text + "\n")
        self.proc.stdin.flush()
        out = []
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            try:
                line = self.lines.get(timeout=0.5)
            except queue.Empty:
                if self.proc.poll() is not None:
                    raise RuntimeError(f"Node {self.node} exited during '{text}': " + "\n".join(out))
                continue
            out.append(line)
            if line == f"DONE {cmd_name}" or line.startswith("ERROR "):
                return "\n".join(out)
        raise TimeoutError(f"Node {self.node} timed out on '{text}': " + "\n".join(out))

    def close(self):
        if self.closed:
            return
        self.closed = True
        if self.proc.poll() is None:
            try:
                self.proc.stdin.write("quit\n")
                self.proc.stdin.flush()
                self.proc.wait(timeout=6)
            except Exception:
                self.proc.kill()
                self.proc.wait(timeout=5)

    def kill(self):
        self.closed = True
        if self.proc.poll() is None:
            self.proc.kill()
            self.proc.wait(timeout=5)


def parse_role(status_out):
    network = ""
    role, term, pin = "", 0, ""
    sources = []
    run_line = ""
    for line in status_out.splitlines():
        if line.startswith("NETWORK "):
            network = line[8:]
        elif line.startswith("ROLE "):
            p = line.split(" ")
            role, term, pin = p[1], int(p[2]), p[3]
        elif line.startswith("SOURCE "):
            sources.append(line)
        elif line.startswith("RUN "):
            run_line = line
    return {"network": network, "role": role, "term": term, "pin": pin, "sources": sources, "run": run_line}


def wait_run(head_proc, state, count, timeout=30):
    deadline = time.monotonic() + timeout
    last = ""
    pattern = re.compile(rf"^RUN [^ ]+ {state} {count} [0-9]+ false false$", re.M)
    while time.monotonic() < deadline:
        try:
            head_proc.cmd("tick", timeout=10)
        except Exception:
            pass
        last = head_proc.cmd("status", timeout=10)
        if pattern.search(last):
            return last
        time.sleep(0.25)
    act = head_proc.cmd("activity", timeout=10)
    raise AssertionError(f"Did not reach RUN {state} {count}:\n{last}\n{act}")


def source_key_for_branch(status_out, branch_substr):
    for line in status_out.splitlines():
        if line.startswith("SOURCE ") and f" {branch_substr} " in line:
            return line.split(" ")[1]
    raise AssertionError(f"Source for {branch_substr} not found in:\n{status_out}")


def clear_homes():
    for name, _ in NODES:
        h = os.path.join(RUN_BASE, f"home-{name}")
        if os.path.exists(h):
            shutil.rmtree(h, ignore_errors=True)
        os.makedirs(h, exist_ok=True)


def check_git_untouched(roots, initial_heads):
    for name, repo in roots.items():
        cur = sh(f'git -C "{repo}" rev-parse HEAD').stdout.strip()
        assert cur == initial_heads[name], f"Git HEAD changed on {name}: {cur} != {initial_heads[name]}"


def tc02_tc03_tc04_suite():
    """Executes TC-02 (4-node L2 discovery & integration), TC-03 (Head link down failover),
    and TC-04 (Live Head link up fencing & rejoin) sequentially on one real L2 bridge cluster."""
    results = {}
    clear_homes()
    reset_firewalls_and_tc()
    url = f"https://github.com/test/phys-cluster-{int(time.time())}.git"
    base_dir = os.path.join(RUN_BASE, "tc02-04")
    roots, initial_heads = init_repos(base_dir, url, 4)

    procs = {}
    try:
        # TC-02: Start Head A (.11) and 3 Guests B/C/D (.12/.13/.14) via UDP multicast/broadcast over pcbr0
        for k, repo in roots.items():
            with open(os.path.join(repo, f"draft-{k}.txt"), "w") as f:
                f.write(f"unsaved-git draft from {k}\n")

        procs["a"] = PeerNodeProc("a", "branch-create", roots["a"], "NodeA", url)
        procs["b"] = PeerNodeProc("b", "branch-join", roots["b"], "NodeB", url)
        procs["c"] = PeerNodeProc("c", "branch-join", roots["c"], "NodeC", url)
        procs["d"] = PeerNodeProc("d", "branch-join", roots["d"], "NodeD", url)

        for _ in range(2):
            for k in ("a", "b", "c", "d"):
                procs[k].cmd("tick")

        wait_run(procs["a"], "CLEAN", 4, timeout=30)
        check_git_untouched(roots, initial_heads)
        st_b = parse_role(procs["b"].cmd("status"))
        prev_c = procs["c"].cmd("preview")
        assert "ERROR" not in prev_c, prev_c
        prev_folder = [l[15:] for l in prev_c.splitlines() if l.startswith("PREVIEW_FOLDER ")][0]
        for k in ("a", "b", "c", "d"):
            with open(os.path.join(prev_folder, f"draft-{k}.txt")) as f:
                assert f.read() == f"unsaved-git draft from {k}\n"

        results["TC-02"] = {
            "status": "PASS",
            "details": f"4 nodes joined via UDP 45454 over pcbr0 (A={procs['a'].endpoint}, B_net={st_b['network']}), CLEAN 4/4 verified on C preview with all 4 drafts and untouched Git HEADs."
        }

        # TC-03: Physical Cable Unplug on Head A (process stays alive, eth0 down!)
        ns_cmd("a", "ip link set eth0 down")
        # Let background 2s scheduler drive disconnect + election naturally while polling status
        deadline = time.monotonic() + 35
        elected_key = None
        elected_term = 1
        survivors = ["b", "c", "d"]
        while time.monotonic() < deadline:
            roles = {k: parse_role(procs[k].cmd("status", timeout=15)) for k in survivors}
            hosts = [k for k in survivors if roles[k]["role"] == "HOST" and roles[k]["term"] >= 2]
            if len(hosts) == 1:
                hk = hosts[0]
                t = roles[hk]["term"]
                others = [k for k in survivors if k != hk]
                if all(roles[ok]["role"] == "GUEST" and roles[ok]["term"] == t and roles[ok]["pin"] == procs[hk].id and roles[ok]["network"] == "ACTIVE" for ok in others):
                    elected_key = hk
                    elected_term = t
                    break
            time.sleep(0.4)

        if elected_key is None:
            diag = {k: procs[k].cmd("status") + "\n" + procs[k].cmd("activity") for k in survivors}
            raise AssertionError("TC-03 failed to elect unique head among 3 survivors: " + json.dumps(diag))

        elected_status = procs[elected_key].cmd("status")
        key_a = source_key_for_branch(elected_status, "feature/a")
        sel_res = procs[elected_key].cmd(f"select {key_a} false")
        assert "ERROR" not in sel_res, sel_res

        follower_keys = [k for k in survivors if k != elected_key]
        with open(os.path.join(roots[follower_keys[0]], "after-unplug.txt"), "w") as f:
            f.write("integrated while A unplugged\n")
        procs[follower_keys[0]].cmd("tick")
        wait_run(procs[elected_key], "CLEAN", 3, timeout=25)
        prev_f2 = procs[follower_keys[1]].cmd("preview")
        assert "ERROR" not in prev_f2, prev_f2
        prev_f2_dir = [l[15:] for l in prev_f2.splitlines() if l.startswith("PREVIEW_FOLDER ")][0]
        with open(os.path.join(prev_f2_dir, "after-unplug.txt")) as f:
            assert f.read() == "integrated while A unplugged\n"

        results["TC-03"] = {
            "status": "PASS",
            "details": f"Head A NIC brought DOWN cleanly while JVM alive; survivors elected single Head={elected_key.upper()} at term=#{elected_term}; deselected A, integrated new draft CLEAN 3/3 and verified preview on {follower_keys[1].upper()}."
        }

        # TC-04: Live Partition Healing (plug eth0 back UP on still-running Head A!)
        ns_cmd("a", "ip link set eth0 up")
        ns_cmd("a", "ip route replace 224.0.0.0/4 dev eth0")

        healed = False
        deadline = time.monotonic() + 25
        last_a = None
        while time.monotonic() < deadline:
            last_a = parse_role(procs["a"].cmd("status", timeout=15))
            if last_a["role"] == "GUEST" and last_a["term"] == elected_term and last_a["pin"] == procs[elected_key].id and last_a["network"] == "ACTIVE":
                healed = True
                break
            time.sleep(0.4)

        assert healed, f"TC-04 live old Head A failed to fence/step down after link up: {last_a}\n" + procs["a"].cmd("activity")

        sel_re = procs[elected_key].cmd(f"select {key_a} true")
        assert "ERROR" not in sel_re, sel_re
        with open(os.path.join(roots["a"], "after-replug.txt"), "w") as f:
            f.write("fenced old head rejoin\n")
        procs["a"].cmd("tick")
        wait_run(procs[elected_key], "CLEAN", 4, timeout=25)
        prev_a = procs["a"].cmd("preview")
        assert "ERROR" not in prev_a, prev_a
        prev_a_dir = [l[15:] for l in prev_a.splitlines() if l.startswith("PREVIEW_FOLDER ")][0]
        with open(os.path.join(prev_a_dir, "after-replug.txt")) as f:
            assert f.read() == "fenced old head rejoin\n"

        results["TC-04"] = {
            "status": "PASS",
            "details": f"Live old Head A re-plugged (eth0 up), automatically fenced & stepped down to GUEST (term=#{last_a['term']}, head={elected_key.upper()}, NETWORK ACTIVE), re-enabled to CLEAN 4/4."
        }
    except Exception as e:
        for tc in ("TC-02", "TC-03", "TC-04"):
            if tc not in results:
                results[tc] = {"status": "FAIL", "details": repr(e)}
                break
    finally:
        for p in procs.values():
            p.close()
        reset_firewalls_and_tc()
    return results


def tc05_symmetric_partition():
    """TC-05: 2-vs-2 symmetric network partition via iptables; verify {C,D} (2/4 < quorum 3) do NOT split-brain."""
    clear_homes()
    reset_firewalls_and_tc()
    url = f"https://github.com/test/phys-tc05-{int(time.time())}.git"
    base_dir = os.path.join(RUN_BASE, "tc05")
    roots, _ = init_repos(base_dir, url, 4)
    procs = {}
    try:
        procs["a"] = PeerNodeProc("a", "branch-create", roots["a"], "NodeA", url)
        procs["b"] = PeerNodeProc("b", "branch-join", roots["b"], "NodeB", url)
        procs["c"] = PeerNodeProc("c", "branch-join", roots["c"], "NodeC", url)
        procs["d"] = PeerNodeProc("d", "branch-join", roots["d"], "NodeD", url)
        for _ in range(2):
            for k in ("a", "b", "c", "d"):
                procs[k].cmd("tick")
        wait_run(procs["a"], "CLEAN", 4, timeout=25)

        # Partition {A(.11), B(.12)} from {C(.13), D(.14)} bidirectionally + multicast/broadcast
        for n in ("a", "b"):
            for peer_ip in ("10.42.0.13", "10.42.0.14"):
                ns_cmd(n, f"iptables -A INPUT -s {peer_ip} -j DROP")
                ns_cmd(n, f"iptables -A OUTPUT -d {peer_ip} -j DROP")
        for n in ("c", "d"):
            for peer_ip in ("10.42.0.11", "10.42.0.12"):
                ns_cmd(n, f"iptables -A INPUT -s {peer_ip} -j DROP")
                ns_cmd(n, f"iptables -A OUTPUT -d {peer_ip} -j DROP")

        # Let 2s scheduler drive disconnect/heartbeat over the 8.5s partition (> failoverTimeoutMs=3000)
        end_part = time.monotonic() + 8.5
        split_detected = False
        while time.monotonic() < end_part:
            rc = parse_role(procs["c"].cmd("status"))
            rd = parse_role(procs["d"].cmd("status"))
            if rc["role"] == "HOST" or rd["role"] == "HOST":
                split_detected = True
                break
            time.sleep(0.4)

        ra = parse_role(procs["a"].cmd("status"))
        rb = parse_role(procs["b"].cmd("status"))
        rc = parse_role(procs["c"].cmd("status"))
        rd = parse_role(procs["d"].cmd("status"))
        assert not split_detected, f"Split-brain during 2-vs-2 partition! C={rc}, D={rd}"
        assert ra["role"] == "HOST" and rb["role"] == "GUEST"
        assert rc["role"] == "GUEST" and rd["role"] == "GUEST"

        # Heal partition
        reset_firewalls_and_tc()
        reconnected = False
        deadline = time.monotonic() + 25
        while time.monotonic() < deadline:
            r_all = {k: parse_role(procs[k].cmd("status")) for k in ("a", "b", "c", "d")}
            hosts = [k for k, v in r_all.items() if v["role"] == "HOST"]
            if len(hosts) == 1 and all(r_all[g]["network"] == "ACTIVE" for g in r_all if g != hosts[0]):
                reconnected = True
                break
            time.sleep(0.4)

        assert reconnected, "Cluster did not converge after healing 2-vs-2 partition"
        with open(os.path.join(roots["c"], "after-partition.txt"), "w") as f:
            f.write("converged after partition\n")
        procs["c"].cmd("tick")
        host_k = [k for k in ("a", "b", "c", "d") if parse_role(procs[k].cmd("status"))["role"] == "HOST"][0]
        wait_run(procs[host_k], "CLEAN", 4, timeout=25)
        return {
            "status": "PASS",
            "details": f"During 8.5s 2-vs-2 firewall partition: A stayed HOST, C/D stayed GUEST (no split-brain, termC={rc['term']}, termD={rd['term']}); healed -> single Head {host_k.upper()} CLEAN 4/4."
        }
    except Exception as e:
        return {"status": "FAIL", "details": repr(e)}
    finally:
        for p in procs.values():
            p.close()
        reset_firewalls_and_tc()


def tc06_degraded_netem():
    """TC-06: Degraded LAN via tc netem (80ms +/- 25ms latency + 5% packet loss) on all 4 veth interfaces."""
    clear_homes()
    reset_firewalls_and_tc()
    url = f"https://github.com/test/phys-tc06-{int(time.time())}.git"
    base_dir = os.path.join(RUN_BASE, "tc06")
    roots, _ = init_repos(base_dir, url, 4)
    procs = {}
    try:
        for name, _ in NODES:
            ns_cmd(name, "tc qdisc add dev eth0 root netem delay 80ms 25ms loss 5%")

        t0 = time.monotonic()
        procs["a"] = PeerNodeProc("a", "branch-create", roots["a"], "NodeA", url, failover_ms=5000, timeout=45)
        procs["b"] = PeerNodeProc("b", "branch-join", roots["b"], "NodeB", url, failover_ms=5000, timeout=45)
        procs["c"] = PeerNodeProc("c", "branch-join", roots["c"], "NodeC", url, failover_ms=5000, timeout=45)
        procs["d"] = PeerNodeProc("d", "branch-join", roots["d"], "NodeD", url, failover_ms=5000, timeout=45)
        for k in ("a", "b", "c", "d"):
            with open(os.path.join(roots[k], f"netem-{k}.txt"), "w") as f:
                f.write(f"sent over lossy netem {k}\n")
        for _ in range(3):
            for k in ("a", "b", "c", "d"):
                try:
                    procs[k].cmd("tick", timeout=15)
                except Exception:
                    pass
        wait_run(procs["a"], "CLEAN", 4, timeout=45)
        prev_d = procs["d"].cmd("preview", timeout=30)
        assert "ERROR" not in prev_d, prev_d
        elapsed = time.monotonic() - t0
        qdisc_stats = ns_cmd("a", "tc -s qdisc show dev eth0").stdout.strip().replace("\n", " | ")
        return {
            "status": "PASS",
            "details": f"All 4 nodes discovered, exchanged mTLS bundles, integrated CLEAN 4/4, and downloaded preview under 80ms+-25ms + 5% packet loss in {elapsed:.1f}s. ({qdisc_stats[:160]})"
        }
    except Exception as e:
        return {"status": "FAIL", "details": repr(e)}
    finally:
        for p in procs.values():
            p.close()
        reset_firewalls_and_tc()


def tc07_udp_firewall_and_manual_join():
    """TC-07: Firewall drops UDP 45454 on Node D -> verify graceful discovery timeout + WORKSPACE_SYNC manual join bypasses UDP block + auto-discovery resumes when unblocked."""
    clear_homes()
    reset_firewalls_and_tc()
    procs = []
    try:
        # Step 1: Block UDP 45454 on Node D
        ns_cmd("d", "iptables -A INPUT -p udp --dport 45454 -j DROP")
        ns_cmd("d", "iptables -A OUTPUT -p udp --dport 45454 -j DROP")
        ns_cmd("d", "iptables -A INPUT -p udp --sport 45454 -j DROP")

        # Step 2: Test WORKSPACE_SYNC manual join while UDP 45454 is blocked
        ws_base = os.path.join(RUN_BASE, "tc07-ws")
        if os.path.exists(ws_base):
            shutil.rmtree(ws_base, ignore_errors=True)
        ws_a = os.path.join(ws_base, "ws-a")
        ws_d = os.path.join(ws_base, "ws-d")
        os.makedirs(ws_a)
        sh(f'git -C "{ws_a}" init -b master')
        sh(f'git -C "{ws_a}" config user.name WsHost')
        sh(f'git -C "{ws_a}" config user.email wshost@example.invalid')
        with open(os.path.join(ws_a, "hello.txt"), "w") as f:
            f.write("initial\n")
        sh(f'git -C "{ws_a}" add . && git -C "{ws_a}" commit -m init')
        sh(f'git clone "{ws_a}" "{ws_d}"')

        head_ws = PeerNodeProc("a", "create", ws_a, "WsHead", None, extra_args=["--bind", "10.42.0.11", "--control", "45455"])
        procs.append(head_ws)
        # Verify auto-join times out gracefully while UDP 45454 is blocked
        auto_err = ""
        try:
            p_fail = PeerNodeProc("d", "auto-join", ws_d, "WsBlocked", None, extra_args=["--timeout", "4"], timeout=15)
            procs.append(p_fail)
            raise AssertionError("auto-join unexpectedly succeeded while UDP 45454 dropped!")
        except RuntimeError as ex:
            auto_err = str(ex)
            assert "No LAN session found" in auto_err, f"Unexpected auto-join failure: {auto_err}"

        # Now manual join via explicit --host 10.42.0.11 --pin head_ws.id while UDP 45454 stays blocked!
        guest_ws = PeerNodeProc("d", "join", ws_d, "WsGuest", None, extra_args=["--host", "10.42.0.11", "--control", "45455", "--pin", head_ws.id, "--bind", "10.42.0.14"])
        procs.append(guest_ws)
        head_ws.cmd("tick")
        head_ws.cmd(f"approve {guest_ws.id} DEVELOPER")
        head_ws.cmd("shared")
        with open(os.path.join(ws_a, "hello.txt"), "w") as f:
            f.write("manual-join-content\n")
        head_ws.cmd("publish")
        guest_ws.cmd("tick")
        st_d = guest_ws.cmd("status")
        assert "hello.txt" in st_d, st_d
        guest_ws.cmd("apply hello.txt")
        with open(os.path.join(ws_d, "hello.txt")) as f:
            assert f.read() == "manual-join-content\n"
        guest_ws.close()
        head_ws.close()

        # Step 3: Now verify unblocking UDP 45454 restores branch-join auto-discovery!
        clear_homes()
        url = f"https://github.com/test/phys-tc07-{int(time.time())}.git"
        roots, _ = init_repos(os.path.join(RUN_BASE, "tc07-br"), url, 2)

        br_a = PeerNodeProc("a", "branch-create", roots["a"], "BrHead", url)
        procs.append(br_a)
        ns_cmd("d", "iptables -F")
        br_d = PeerNodeProc("d", "branch-join", roots["b"], "BrUnblocked", url)
        procs.append(br_d)
        br_a.cmd("tick")
        br_d.cmd("tick")
        wait_run(br_a, "CLEAN", 2, timeout=20)
        return {
            "status": "PASS",
            "details": "While UDP 45454 dropped on Node D: auto-join cleanly failed ('No LAN session found'), WORKSPACE_SYNC manual join synced hello.txt over TLS 1.3; unblocking UDP restored branch-join CLEAN 2/2."
        }
    except Exception as e:
        return {"status": "FAIL", "details": repr(e)}
    finally:
        for p in procs:
            p.close()
        reset_firewalls_and_tc()


def tc08_mid_session_head_ip_change():
    """TC-08: Head A changes physical IPv4 (10.42.0.11 -> 10.42.0.21) mid-session; verify Guests re-discover & stay connected cleanly."""
    clear_homes()
    reset_firewalls_and_tc()
    url = f"https://github.com/test/phys-tc08-{int(time.time())}.git"
    base_dir = os.path.join(RUN_BASE, "tc08")
    roots, _ = init_repos(base_dir, url, 3)
    procs = {}
    try:
        procs["a"] = PeerNodeProc("a", "branch-create", roots["a"], "NodeA", url, failover_ms=8000)
        procs["b"] = PeerNodeProc("b", "branch-join", roots["b"], "NodeB", url, failover_ms=8000)
        procs["c"] = PeerNodeProc("c", "branch-join", roots["c"], "NodeC", url, failover_ms=8000)
        for _ in range(2):
            for k in ("a", "b", "c"):
                procs[k].cmd("tick")
        wait_run(procs["a"], "CLEAN", 3, timeout=25)

        # Dynamically swap IPv4 on Head A while process keeps running!
        ns_cmd("a", "ip addr add 10.42.0.21/24 brd 10.42.0.255 dev eth0")
        ns_cmd("a", "ip addr del 10.42.0.11/24 dev eth0")

        deadline = time.monotonic() + 20
        reconnected = False
        last_b = {}
        last_c = {}
        while time.monotonic() < deadline:
            for k in ("a", "b", "c"):
                try:
                    procs[k].cmd("tick", timeout=6)
                except Exception:
                    pass
            last_b = parse_role(procs["b"].cmd("status"))
            last_c = parse_role(procs["c"].cmd("status"))
            if last_b["network"] == "ACTIVE" and last_c["network"] == "ACTIVE" and last_b["pin"] == procs["a"].id and last_c["pin"] == procs["a"].id:
                reconnected = True
                break
            time.sleep(0.5)

        assert reconnected, f"Guests failed to follow Head A after IPv4 change 10.42.0.11 -> 10.42.0.21! B={last_b}, C={last_c}"

        with open(os.path.join(roots["b"], "after-ip-swap.txt"), "w") as f:
            f.write("synced after IP change\n")
        procs["b"].cmd("tick")
        wait_run(procs["a"], "CLEAN", 3, timeout=25)
        prev_c = procs["c"].cmd("preview")
        assert "ERROR" not in prev_c, prev_c
        prev_dir = [l[15:] for l in prev_c.splitlines() if l.startswith("PREVIEW_FOLDER ")][0]
        with open(os.path.join(prev_dir, "after-ip-swap.txt")) as f:
            assert f.read() == "synced after IP change\n"
        return {
            "status": "PASS",
            "details": f"Head A swapped live IPv4 10.42.0.11 -> 10.42.0.21; B and C rediscovered new IP over pcbr0 (A remained HOST term #{last_b['term']}), integrated CLEAN 3/3 and verified preview on C."
        }
    except Exception as e:
        return {"status": "FAIL", "details": repr(e)}
    finally:
        for p in procs.values():
            p.close()
        # Restore 10.42.0.11 on Node A
        ns_cmd("a", "ip addr replace 10.42.0.11/24 brd 10.42.0.255 dev eth0", check=False)
        ns_cmd("a", "ip addr del 10.42.0.21/24 dev eth0 2>/dev/null || true", check=False)
        reset_firewalls_and_tc()


def tc09_two_node_handoff_and_link_drop():
    """TC-09: 2-node controlled HANDOFF A->B over L2 switch, immediate cable unplug on A, B keeps leading, A replugs as GUEST."""
    clear_homes()
    reset_firewalls_and_tc()
    url = f"https://github.com/test/phys-tc09-{int(time.time())}.git"
    base_dir = os.path.join(RUN_BASE, "tc09")
    roots, _ = init_repos(base_dir, url, 2)
    procs = {}
    try:
        procs["a"] = PeerNodeProc("a", "branch-create", roots["a"], "NodeA", url)
        procs["b"] = PeerNodeProc("b", "branch-join", roots["b"], "NodeB", url)
        for _ in range(2):
            procs["a"].cmd("tick")
            procs["b"].cmd("tick")
        wait_run(procs["a"], "CLEAN", 2, timeout=20)

        h_res = procs["a"].cmd(f"handoff {procs['b'].id}")
        assert "ERROR" not in h_res, h_res
        ra = parse_role(procs["a"].cmd("status"))
        rb = parse_role(procs["b"].cmd("status"))
        assert ra["role"] == "GUEST" and ra["term"] == 2 and ra["pin"] == procs["b"].id
        assert rb["role"] == "HOST" and rb["term"] == 2

        # Unplug A immediately after handoff!
        ns_cmd("a", "ip link set eth0 down")
        with open(os.path.join(roots["b"], "b-solo-after-handoff.txt"), "w") as f:
            f.write("b leading\n")
        for _ in range(3):
            procs["b"].cmd("tick")
            time.sleep(0.3)
        rb_mid = parse_role(procs["b"].cmd("status"))
        assert rb_mid["role"] == "HOST" and rb_mid["term"] == 2

        # Replug A and push change from A -> CLEAN 2/2 under new Head B
        ns_cmd("a", "ip link set eth0 up")
        ns_cmd("a", "ip route replace 224.0.0.0/4 dev eth0")
        with open(os.path.join(roots["a"], "a-after-handoff-replug.txt"), "w") as f:
            f.write("a after replug\n")
        for _ in range(4):
            procs["a"].cmd("tick")
            procs["b"].cmd("tick")
            time.sleep(0.25)
        wait_run(procs["b"], "CLEAN", 2, timeout=25)
        prev_a = procs["a"].cmd("preview")
        assert "ERROR" not in prev_a, prev_a
        prev_dir = [l[15:] for l in prev_a.splitlines() if l.startswith("PREVIEW_FOLDER ")][0]
        with open(os.path.join(prev_dir, "b-solo-after-handoff.txt")) as f:
            assert f.read() == "b leading\n"
        with open(os.path.join(prev_dir, "a-after-handoff-replug.txt")) as f:
            assert f.read() == "a after replug\n"
        return {
            "status": "PASS",
            "details": "2-node HANDOFF A->B promoted B cleanly to term #2; A survived immediate eth0 down & up as GUEST, both changes integrated to CLEAN 2/2 and verified via TLS preview."
        }
    except Exception as e:
        return {"status": "FAIL", "details": repr(e)}
    finally:
        for p in procs.values():
            p.close()
        ns_cmd("a", "ip link set eth0 up", check=False)
        ns_cmd("a", "ip route replace 224.0.0.0/4 dev eth0", check=False)
        reset_firewalls_and_tc()


def tc10_conflict_and_5mib_binary():
    """TC-10: 3-node Conflict resolution + 5 MiB binary file transfer & exact SHA-256 verification over L2 switch."""
    clear_homes()
    reset_firewalls_and_tc()
    url = f"https://github.com/test/phys-tc10-{int(time.time())}.git"
    base_dir = os.path.join(RUN_BASE, "tc10")
    roots, _ = init_repos(base_dir, url, 3)
    procs = {}
    try:
        # 5 MiB deterministic binary file on Node A
        payload_path = os.path.join(roots["a"], "payload-5mb.bin")
        block = bytes((i * 131 + 17) & 0xFF for i in range(4096)) * (5 * 1024 * 1024 // 4096)
        expected_sha = hashlib.sha256(block).hexdigest()
        with open(payload_path, "wb") as f:
            f.write(block)

        # Conflicting changes on same line of shared.txt on B and C
        with open(os.path.join(roots["b"], "shared.txt"), "w") as f:
            f.write("line from node B\n")
        with open(os.path.join(roots["c"], "shared.txt"), "w") as f:
            f.write("line from node C\n")

        procs["a"] = PeerNodeProc("a", "branch-create", roots["a"], "NodeA", url)
        procs["b"] = PeerNodeProc("b", "branch-join", roots["b"], "NodeB", url)
        procs["c"] = PeerNodeProc("c", "branch-join", roots["c"], "NodeC", url)
        for _ in range(2):
            for k in ("a", "b", "c"):
                procs[k].cmd("tick")

        wait_run(procs["a"], "CONFLICT", 3, timeout=30)

        resolved_file = os.path.join(RUN_BASE, "resolved-shared.txt")
        with open(resolved_file, "w") as f:
            f.write("merged line B+C\n")
        res = procs["a"].cmd(f"resolve shared.txt {resolved_file}")
        assert "ERROR" not in res, res
        wait_run(procs["a"], "CLEAN", 3, timeout=25)

        t0 = time.monotonic()
        prev_b = procs["b"].cmd("preview", timeout=40)
        elapsed_ms = (time.monotonic() - t0) * 1000.0
        assert "ERROR" not in prev_b, prev_b
        prev_dir = [l[15:] for l in prev_b.splitlines() if l.startswith("PREVIEW_FOLDER ")][0]
        with open(os.path.join(prev_dir, "shared.txt")) as f:
            assert f.read() == "merged line B+C\n"
        with open(os.path.join(prev_dir, "payload-5mb.bin"), "rb") as f:
            got_bytes = f.read()
        got_sha = hashlib.sha256(got_bytes).hexdigest()
        assert len(got_bytes) == 5 * 1024 * 1024 and got_sha == expected_sha, f"SHA mismatch {got_sha} != {expected_sha}"

        return {
            "status": "PASS",
            "details": f"3-node CONFLICT detected -> resolved on Head A -> CLEAN 3/3; Guest B downloaded 5,242,880-byte binary preview over TLS in {elapsed_ms:.1f} ms with matching SHA-256 ({got_sha[:16]}...)."
        }
    except Exception as e:
        return {"status": "FAIL", "details": repr(e)}
    finally:
        for p in procs.values():
            p.close()
        reset_firewalls_and_tc()


def main():
    os.makedirs(EVIDENCE_DIR, exist_ok=True)
    os.makedirs(RUN_BASE, exist_ok=True)
    all_results = {}
    setup_network()
    try:
        r234 = tc02_tc03_tc04_suite()
        all_results.update(r234)
        print("SUITE_2_4:", json.dumps(r234, ensure_ascii=False), flush=True)

        for tc_id, fn in [
            ("TC-05", tc05_symmetric_partition),
            ("TC-06", tc06_degraded_netem),
            ("TC-07", tc07_udp_firewall_and_manual_join),
            ("TC-08", tc08_mid_session_head_ip_change),
            ("TC-09", tc09_two_node_handoff_and_link_drop),
            ("TC-10", tc10_conflict_and_5mib_binary),
        ]:
            res = fn()
            all_results[tc_id] = res
            print(f"{tc_id}:", json.dumps(res, ensure_ascii=False), flush=True)
    finally:
        cleanup_network()

    out_path = os.path.join(EVIDENCE_DIR, "wsl-lab-results.json")
    with open(out_path, "w", encoding="utf-8") as f:
        json.dump(all_results, f, indent=2, ensure_ascii=False)
    print("WROTE:", out_path)


if __name__ == "__main__":
    main()
