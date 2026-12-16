"""Hash the code, build recipes and tests from the project root. Exclude local configuration and build output."""
from hashlib import sha256
from pathlib import Path
import sys

root = Path(__file__).resolve().parents[2]
folders = ("backend/.mvn", "backend/docker", "backend/scripts", "backend/src", "frontend/src", "frontend/tests")
files = set("""
compose.demo.yaml compose.synthetic.yaml compose.production.yaml compose.smtp.yaml backend/Dockerfile backend/compose.yaml
backend/mvnw backend/mvnw.cmd backend/pom.xml backend/.dockerignore frontend/.dockerignore
frontend/Dockerfile frontend/package.json frontend/package-lock.json frontend/vite.config.ts
frontend/index.html frontend/tsconfig.json frontend/nginx.conf frontend/eslint.config.js
frontend/playwright.config.ts""".split())
for folder in folders:
    for entry in (root / folder).rglob("*"):
        if entry.is_file() and "__pycache__" not in entry.parts and not entry.name.startswith(".env"):
            files.add(entry.relative_to(root).as_posix())
manifest = "".join(f"{sha256((root / name).read_bytes()).hexdigest()}  {name}\n"
                   for name in sorted(files)).encode("utf-8")
path = root / "reports/verification/release-candidate/ci.sha256"
if sys.argv[1:] == ["--record"]:
    with path.open("xb") as out:
        out.write(manifest)
elif path.read_bytes() != manifest:
    raise SystemExit("Release files differ from the frozen manifest.")
print(len(files), "files. SHA-256", sha256(manifest).hexdigest())
