"""核对最终 WAR，避免增量构建把其他分支的迁移或前端文件打进包。"""

from pathlib import Path
from zipfile import ZipFile


ROOT = Path(__file__).resolve().parents[2]


def check_tree(war: ZipFile, source: Path, destination: str) -> None:
    prefix = f"WEB-INF/classes/{destination}/"
    expected = {
        prefix + path.relative_to(source).as_posix(): path
        for path in source.rglob("*") if path.is_file()
    }
    if not expected:
        raise SystemExit(f"No build inputs in {source}")
    actual = [entry.filename for entry in war.infolist()
              if entry.filename.startswith(prefix) and not entry.is_dir()]
    if sorted(actual) != sorted(expected):
        raise SystemExit(f"WAR {destination} mismatch: missing={sorted(expected.keys() - set(actual))}, "
                         f"extra={sorted(set(actual) - expected.keys())}, duplicates={len(actual) - len(set(actual))}")
    for name, path in expected.items():
        if war.read(name) != path.read_bytes():
            raise SystemExit(f"WAR has stale content: {name}")
    print(f"[check] WAR {destination}: {len(actual)} files match")


if __name__ == "__main__":
    with ZipFile(ROOT / "target/activity-assistant-2.0.0.war") as archive:
        check_tree(archive, ROOT / "src/main/resources/db/migration", "db/migration")
        check_tree(archive, ROOT / "web/dist", "static")
