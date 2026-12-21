"""Local closed-loop or paced HTTP load. Only targets a disposable internal Compose network."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import tempfile
import threading
import time
import uuid

ROOT = Path(__file__).resolve().parents[2]
FIXTURES = ROOT / "scripts/qa/fixtures"
WAR = ROOT / "target/activity-assistant-2.0.0.war"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--seconds", type=int, default=300)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--smoke", action="store_true")
    mode.add_argument("--rate", type=int, help="Pace the steady stage at 1 to 1000 requests per second")
    mode.add_argument("--soak-seconds", type=int, help="Append a 96-client endurance phase after recovery")
    parser.add_argument("--churn", action="store_true", help="Also alternate writes while polling form statistics")
    args = parser.parse_args()
    output = args.output.resolve()
    if output.is_relative_to(ROOT) or output.exists() or not 60 <= args.seconds <= 3600:
        parser.error("Use a new file outside the repository and 60 to 3600 seconds")
    output.parent.mkdir(exist_ok=True, parents=True)
    project = "sm-load-" + uuid.uuid4().hex[:12]
    image = "sailor-moon-load:" + project
    stages = [["warmup", 12, 20], ["steady", 96, args.seconds], ["peak", 192, 60], ["recovery", 12, 30]]
    if args.smoke:
        stages = [["warmup", 12, 5]]
    elif args.rate is not None:
        if not 1 <= args.rate <= 1000:
            parser.error("Rate must be between 1 and 1000")
        stages = [stages[0], ["paced", 96, args.seconds, args.rate]]
    elif args.soak_seconds is not None:
        if not 60 <= args.soak_seconds <= 3600:
            parser.error("Soak duration must be between 60 and 3600 seconds")
        stages.append(["soak", 96, args.soak_seconds])
    report = {"project": project, "war": hashlib.sha256(WAR.read_bytes()).hexdigest(), "success": False,
              "stages": stages, "churn": args.churn, "measurements": [], "samples": []}
    env = dict(os.environ, COMPOSE_DISABLE_ENV_FILE="true", COMPOSE_FILE="", COMPOSE_PROFILES="", COMPOSE_ENV_FILES="")
    print(project, report["war"], flush=True)

    def run(*cmd, data=None, check=True, timeout=180):
        return subprocess.run(cmd, input=data, check=check, cwd=ROOT, env=env,
                              text=True, encoding="utf-8", stdout=subprocess.PIPE, timeout=timeout).stdout.strip()

    with tempfile.TemporaryDirectory(prefix=project) as temp:
        config = Path(temp) / "compose.json"
        spec = json.loads((ROOT / "compose.test.yml").read_text(encoding="utf-8"))
        pg, api = spec["services"]["postgres"], spec["services"]["api"]
        pg["command"] = ["postgres", "-c", "shared_preload_libraries=pg_stat_statements"]
        api.pop("ports")
        api.pop("profiles")
        api["depends_on"].pop("ai")
        api.update(image=image, networks=["internal"])
        api["environment"].update(PUBLIC_BASE_URL="http://api:8080", AI_SERVICE_URL="http://127.0.0.1:1")
        driver = {"image": "node:22-alpine", "networks": ["internal"],
                  "volumes": [{"type": "bind", "source": str(FIXTURES / "load.mjs"),
                               "target": "/load.mjs", "read_only": True}]}
        spec["services"] = {"postgres": pg, "api": api, "driver": driver}
        config.write_text(json.dumps(spec), encoding="utf-8")
        dc = ["docker", "compose", "-p", project, "-f", str(config)]
        load = [*dc, "run", "-T", "--rm", "--no-deps", "driver", "node", "/load.mjs"]

        def sql(query):
            return run(*dc, "exec", "-T", "postgres", "psql", "-XqAt", "-v", "ON_ERROR_STOP=1",
                       "-U", "e2etest", "-d", "e2etest", data=query)

        stop = threading.Event()

        def sample():
            start = time.monotonic()
            while not stop.wait(15):
                try:
                    counts = sql("""SELECT json_build_object('active',count(*) filter(where state='active'),
                      'waiting',count(*) filter(where wait_event_type='Lock'),
                      'db_bytes',pg_database_size(current_database())) FROM pg_stat_activity
                      WHERE datname=current_database() AND pid<>pg_backend_pid()""")
                    stats = run(*dc, "exec", "-T", "api", "cat", "/sys/fs/cgroup/memory.current",
                                "/sys/fs/cgroup/cpu.stat")
                    report["samples"].append(dict(json.loads(counts), sec=round(time.monotonic()-start),
                        api_bytes=int(stats.splitlines()[0]), api_cpu_us=int(stats.splitlines()[1].split()[1])))
                except Exception as error:
                    print("Sample unavailable:", error, flush=True)

        started = built = False
        stage = "build"
        try:
            run("docker", "build", "-f", "scripts/qa/fixtures/Dockerfile.api-runtime", "-t", image, ".", timeout=300)
            built = True
            stage = "startup"
            started = True
            run(*dc, "up", "-d", "--no-build", "api")
            stage = "fixtures"
            run(*load, "init", timeout=240)
            sql((FIXTURES / "load.sql").read_text(encoding="utf-8"))
            stage = "load"
            monitor = threading.Thread(target=sample, daemon=True)
            monitor.start()
            command = [*load, json.dumps(stages)]
            if args.churn:
                command.append("--churn")
            with subprocess.Popen(command, cwd=ROOT, env=env, stdout=subprocess.PIPE,
                                  text=True, encoding="utf-8") as process:
                for line in process.stdout:
                    print(line.strip(), flush=True)
                    report["measurements"].append(json.loads(line))
                if process.wait():
                    raise RuntimeError("Load generator failed")
            stop.set()
            monitor.join()
            stage = "verification"
            report["sql"] = json.loads(sql("""SELECT json_agg(q) FROM (
              SELECT calls,round(total_exec_time::numeric,1) AS total_ms,rows,
              left(regexp_replace(query,'[[:space:]]+',' ','g'),200) AS statement
              FROM pg_stat_statements WHERE dbid=(SELECT oid FROM pg_database WHERE datname=current_database())
              ORDER BY total_exec_time DESC LIMIT 25) q"""))
            report["counts"] = json.loads(sql("""SELECT json_build_object(
              'active',count(*) filter (where form_id='large' and status='active'),
              'cancelled',count(*) filter (where form_id='race' and status='cancelled'),
              'total',count(*),'errors',(SELECT count(*) FROM error_logs WHERE status_code>=500),
              'logs',(SELECT count(*) FROM operation_logs)) FROM registrations"""))
            # Only mixed traffic uses these two routes. Check for lost, duplicated or misattributed records.
            report["audit"] = json.loads(sql("""SELECT json_build_object(
              'requests',count(*),'unique_traces',count(DISTINCT trace_id),
              'wrong_scope',count(*) FILTER(WHERE organization_id IS DISTINCT FROM (SELECT id FROM organizations)
                                            OR account_id IS NULL))
              FROM operation_logs WHERE endpoint IN ('/portal/dashboard','/notifications')"""))
            expected_logs = sum(m["routes"][route]["count"] for m in report["measurements"] if "routes" in m
                                for route in ("dashboard", "notifications"))
            report["audit"]["expected"] = expected_logs
            print(report["audit"], flush=True)
            print(report["counts"], flush=True)
            counts = report["counts"]
            cancelled = 128 if args.churn else 32
            report["success"] = (counts["active"] == 10001 and counts["cancelled"] == cancelled
                                 and counts["total"] == 10001 + cancelled and not counts["errors"]
                                 and report["audit"]["requests"] == report["audit"]["unique_traces"] == expected_logs
                                 and not report["audit"]["wrong_scope"]
                                 and not any(m.get("errors") or m.get("race", {}).get("mismatches")
                                             or any(result != "ok" for result in m.get("logins", []))
                                             for m in report["measurements"]))
        except Exception as error:
            # 保留中断位置，避免将未启动的测试当成零错误的压测或混入可比较的样本。
            report["failure"] = {"stage": stage, "type": type(error).__name__}
            raise
        finally:
            stop.set()
            try:
                output.write_text(json.dumps(report, indent=2), encoding="utf-8")
            finally:
                if started:
                    run(*dc, "down", "-v", "--remove-orphans", check=False)
                if built:
                    run("docker", "image", "rm", image, check=False)
    if not report["success"]:
        raise SystemExit("HTTP or consistency checks failed, see report")


if __name__ == "__main__":
    main()
