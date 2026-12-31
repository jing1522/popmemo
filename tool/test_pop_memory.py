"""Offline JVM execution of current production memory classes (no Android runtime).

Usage: python tool/test_pop_memory.py
Uses installed JDK 17 + Gradle's existing Groovy JSON jars, never downloads.
The tiny org.json adapter delegates real parsing/serialization to Groovy. Android
Context/prefs are in-memory fixtures; this does not validate Android disk I/O/UI.
Generated classes, JSON samples, logs and source hashes go under _tmp/.
"""
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
from datetime import datetime, timezone

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "_tmp" / "pop-memory-runtime"
JDK = Path(os.environ.get("POPMEMO_TEST_JDK", r"C:\Program Files\Java\jdk-17"))
LIB = Path(os.environ.get("POPMEMO_TEST_GRADLE_LIB", r"D:\qingting\tools\gradle-8.11.1\lib"))
PRODUCTION = [ROOT / "src/main/java/com/popmemo" / (name + ".java")
              for name in ("AiMemory", "AiMemoryStore", "AiChatStore", "MemoryActivity")]


def hashes():
    return {str(p.relative_to(ROOT)): hashlib.sha256(p.read_bytes()).hexdigest() for p in PRODUCTION}


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    log_path = OUT / "run.log"
    results = {"startedAt": datetime.now(timezone.utc).isoformat(),
               "runtime": "JDK 17; in-memory Android prefs; org.json adapter backed by local Groovy JSON",
               "limitations": "No Android UI, real SharedPreferences disk I/O, or device/network calls.",
               "sourceHashesBefore": hashes(), "commands": []}
    status = 1
    with log_path.open("w", encoding="utf-8") as log:
        def emit(text):
            print(text, flush=True)
            log.write(text + "\n")
            log.flush()

        def run(args):
            args = [str(a) for a in args]
            results["commands"].append(args)
            emit("COMMAND " + subprocess.list2cmdline(args))
            proc = subprocess.run(args, cwd=ROOT, capture_output=True, encoding="utf-8", errors="replace")
            emit(proc.stdout.rstrip())
            if proc.stderr:
                emit(proc.stderr.rstrip())
            emit("EXIT " + str(proc.returncode))
            if proc.returncode:
                raise RuntimeError("Command failed")
            return proc.stdout

        try:
            jars = [LIB / "groovy-3.0.22.jar", LIB / "groovy-json-3.0.22.jar"]
            for file in [JDK / "bin/javac.exe", JDK / "bin/java.exe", *jars]:
                if not file.is_file():
                    raise FileNotFoundError(file)
            classes = OUT / "classes"
            classes.mkdir(exist_ok=True)
            fixtures = sorted((ROOT / "tool/pop_memory_test").rglob("*.java"))
            cp = os.pathsep.join(str(jar) for jar in jars)
            run([JDK / "bin/javac.exe", "-encoding", "UTF-8", "--release", "17",
                 "-cp", cp, "-d", classes, *fixtures, *PRODUCTION[:3]])
            output = run([JDK / "bin/java.exe", "-Dfile.encoding=UTF-8", "-ea", "-cp",
                          str(classes) + os.pathsep + cp, "com.popmemo.MemoryRuntimeTest", OUT])
            results["cases"] = [line for line in output.splitlines() if line.startswith("PASS ")]
            if "ALL_CASES_PASSED" not in output:
                raise AssertionError("Missing test completion marker")
            snapshot = json.loads((OUT / "persisted-memory.json").read_text(encoding="utf-8"))
            assert snapshot["formatVersion"] == 1
            assert 0 < len(snapshot["items"]) <= 40
            for entry in snapshot["items"]:
                assert set(entry) == {"key", "text", "category", "evidence", "updatedAt", "expiresAt"}
                assert isinstance(entry["updatedAt"], int)
                assert isinstance(entry["expiresAt"], int)
            emit("PASS independent_python_json_parse: version, fields, integer timestamps, capacity")
            results["independentJsonParse"] = "passed"
            status = 0
        except Exception as exc:
            emit("FAIL " + repr(exc))
            results["error"] = repr(exc)
        finally:
            results["sourceHashesAfter"] = hashes()
            results["productionUnchanged"] = results["sourceHashesBefore"] == results["sourceHashesAfter"]
            if not results["productionUnchanged"]:
                emit("FAIL production source changed during test execution")
                status = 1
            else:
                emit("PASS production_source_unchanged")
            results["exitCode"] = status
            results["finishedAt"] = datetime.now(timezone.utc).isoformat()
            (OUT / "results.json").write_text(json.dumps(results, ensure_ascii=False, indent=2), encoding="utf-8")
            emit("RESULTS " + str(OUT / "results.json"))
    return status


if __name__ == "__main__":
    sys.exit(main())
