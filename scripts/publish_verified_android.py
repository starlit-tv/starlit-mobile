"""Publish only the signed APKs of a verified original-repository build."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile

MOBILE = "starlit-tv/starlit-mobile"
SIGNER = "Beelzebub2/starlit"
WORKFLOW = ".github/workflows/mobile-android-sign.yml"
LEGACY_NAME = "Starlit-Android-arm64-v8a-1.34.0.apk"
LEGACY_SHA256 = "703a83c169161d3b31df5207d206ffc34c38123602cb1eaca84a2716fe242d11"
ABIS = ("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
ROOT = Path(__file__).resolve().parents[1]


def command(*args):
    return subprocess.check_output(args, cwd=ROOT, text=True, encoding="utf-8").strip()


def api(path):
    return json.loads(command("gh", "api", path))


def require(condition, message):
    if not condition:
        raise ValueError(message)


def sha256(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def release_version(tag):
    match = re.fullmatch(r"v(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)", tag)
    require(match, "A stable release tag is required")
    major, minor, patch = map(int, match.groups())
    code = major * 10000 + minor * 100 + patch
    require(minor < 100 and patch < 100 and 13400 < code <= 2147483647,
            "Release version must advance the original Android version")
    return tag[1:], code


def verify_manifest(directory, version):
    names = {f"Starlit-Android-{abi}-{version}.apk" for abi in ABIS}
    files = {path.name for path in directory.iterdir() if path.is_file() and not path.is_symlink()}
    require(files == names | {"SHA256SUMS.txt", "RELEASE-NOTES.md", "SOURCE-COMMIT.txt"}
            and len(list(directory.iterdir())) == len(files), "Unexpected signed artifact files")
    manifest = {}
    for line in (directory / "SHA256SUMS.txt").read_text(encoding="utf-8").splitlines():
        match = re.fullmatch(r"([0-9a-f]{64})  ([A-Za-z0-9_.-]+)", line)
        require(match, "Malformed APK checksum manifest")
        digest, name = match.groups()
        require(name in names and name not in manifest, "Unexpected or duplicate APK checksum")
        manifest[name] = digest
    require(set(manifest) == names, "Incomplete APK checksum manifest")
    for name, digest in manifest.items():
        require(sha256(directory / name) == digest, f"Checksum mismatch: {name}")
    return manifest


def certificate(apk, tools):
    java = str(Path(os.environ["JAVA_HOME"]) / "bin" / ("java.exe" if os.name == "nt" else "java"))
    result = command(java, "-jar", str(tools / "lib" / "apksigner.jar"),
                     "verify", "--print-certs", str(apk))
    digests = re.findall(r"^Signer #[0-9]+ certificate SHA-256 digest: ([a-fA-F0-9]{64})$",
                         result, re.MULTILINE)
    require(len(digests) == 1, "Expected exactly one verified APK signing certificate")
    return digests[0].lower()


def verify_packages(directory, legacy, tools, version, code):
    require(sha256(legacy) == LEGACY_SHA256, "Original APK digest mismatch")
    expected = certificate(legacy, tools)
    aapt = str(tools / ("aapt.exe" if os.name == "nt" else "aapt"))
    for abi in ABIS:
        apk = directory / f"Starlit-Android-{abi}-{version}.apk"
        require(certificate(apk, tools) == expected, f"Signing certificate mismatch: {abi}")
        badging = command(aapt, "dump", "badging", str(apk))
        require(f"package: name='com.starlit.app' versionCode='{code}' versionName='{version}'"
                in badging, f"Wrong APK identity or version: {abi}")
        require(f"'{abi}'" in badging, f"Wrong APK architecture: {abi}")


def verify_run(run, expected_signer):
    require(run.get("head_sha") == expected_signer, "Signing workflow revision mismatch")
    require(run.get("head_branch") == "Dev" and run.get("event") == "workflow_dispatch"
            and run.get("path", "").split("@")[0] == WORKFLOW, "Unexpected signing workflow")
    require(run.get("status") == "completed" and run.get("conclusion") == "success",
            "Signing workflow has not completed successfully")
    require(run.get("repository", {}).get("full_name") == SIGNER, "Unexpected signing repository")


def verify_source(source, tag):
    require(re.fullmatch(r"[a-f0-9]{40}", source), "Expected a full source commit SHA")
    require(command("git", "remote", "get-url", "origin") == f"https://github.com/{MOBILE}.git",
            "Run from the mobile repository")
    require(command("git", "rev-parse", "HEAD") == source
            and not command("git", "status", "--porcelain"), "Source worktree differs or is dirty")
    require(api(f"repos/{MOBILE}/branches/Dev")["commit"]["sha"] == source,
            "Mobile Dev moved; review the new source")
    command("node", ".github/release-policy.mjs", "verify", tag)


def verify_signing_definition(signer_sha, builder_sha):
    import base64

    wrapper = api(f"repos/{SIGNER}/contents/{WORKFLOW}?ref={signer_sha}")
    definition = base64.b64decode(wrapper["content"]).decode("utf-8")
    expected = f"uses: {MOBILE}/.github/workflows/android-build-sign.yml@{builder_sha}"
    require(expected in definition, "Signing launcher does not use the reviewed builder")
    current = command("git", "rev-parse", "HEAD:.github/workflows/android-build-sign.yml")
    reviewed = api(f"repos/{MOBILE}/contents/.github/workflows/android-build-sign.yml?ref={builder_sha}")
    require(current == reviewed["sha"], "Reviewed builder differs from the release source")


def release_assets(tag):
    releases = json.loads(command("gh", "api", f"repos/{MOBILE}/releases?per_page=100",
                                  "--paginate", "--slurp"))
    return [release for page in releases for release in page if release["tag_name"] == tag]


def ensure_tag(tag, source):
    def remote_tags():
        return dict((ref, sha) for sha, ref in
                    (line.split() for line in command("git", "ls-remote", "--tags", "origin",
                                                     f"refs/tags/{tag}", f"refs/tags/{tag}^{{}}").splitlines()))
    refs = remote_tags()
    if not refs:
        local = command("git", "tag", "--list", tag)
        if local:
            require(command("git", "cat-file", "-t", f"refs/tags/{tag}") == "tag"
                    and command("git", "rev-parse", f"refs/tags/{tag}^{{}}") == source,
                    "Local annotated release tag mismatch")
        else:
            command("git", "tag", "-a", tag, source, "-m", f"Starlit Mobile {tag[1:]}")
        command("git", "push", "origin", f"refs/tags/{tag}")
        refs = remote_tags()
    require(refs.get(f"refs/tags/{tag}^{{}}") == source, "Remote annotated release tag mismatch")


def verify_release(release, directory, manifest, draft):
    expected = dict(manifest)
    expected["SHA256SUMS.txt"] = sha256(directory / "SHA256SUMS.txt")
    assets = release["assets"]
    require(release["draft"] == draft and len(assets) == len(expected), "Wrong release state or asset count")
    for asset in assets:
        name = asset["name"]
        require(name in expected and asset["state"] == "uploaded"
                and asset["digest"] == "sha256:" + expected.pop(name), "Published asset digest mismatch")
        require(asset["size"] == (directory / name).stat().st_size, "Published asset size mismatch")
    require(not expected, "Missing release assets")


def publish(args, directory, manifest):
    verify_source(args.source_sha, args.tag)
    releases = release_assets(args.tag)
    require(not releases, "Release already exists; inspect it rather than overwriting it")
    ensure_tag(args.tag, args.source_sha)
    assets = [str(directory / name) for name in sorted(manifest)]
    command("gh", "release", "create", args.tag, "--repo", MOBILE, "--verify-tag", "--draft",
            "--title", f"Starlit Mobile {args.tag[1:]}", "--notes-file", str(directory / "RELEASE-NOTES.md"),
            *assets, str(directory / "SHA256SUMS.txt"))
    drafts = release_assets(args.tag)
    require(len(drafts) == 1, "Draft release could not be verified")
    verify_release(drafts[0], directory, manifest, True)
    command("gh", "release", "edit", args.tag, "--repo", MOBILE, "--draft=false", "--latest")
    release = api(f"repos/{MOBILE}/releases/latest")
    require(release["tag_name"] == args.tag and release["published_at"], "Release not published")
    verify_release(release, directory, manifest, False)
    print(f"Published {release['html_url']}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--tag", required=True)
    parser.add_argument("--source-sha", required=True)
    parser.add_argument("--signer-sha", required=True)
    parser.add_argument("--builder-sha", required=True)
    parser.add_argument("--run-id", type=int, required=True)
    parser.add_argument("--build-tools", type=Path, required=True)
    parser.add_argument("--scratch-root", type=Path, required=True)
    parser.add_argument("--publish", action="store_true", help="Publish after all verification succeeds")
    args = parser.parse_args()
    version, code = release_version(args.tag)
    require(all(re.fullmatch(r"[a-f0-9]{40}", sha) for sha in (args.signer_sha, args.builder_sha)),
            "Full reviewed signing and builder commit SHAs are required")
    verify_source(args.source_sha, args.tag)
    verify_run(api(f"repos/{SIGNER}/actions/runs/{args.run_id}"), args.signer_sha)
    verify_signing_definition(args.signer_sha, args.builder_sha)
    with tempfile.TemporaryDirectory(prefix="starlit-signed-release-", dir=args.scratch_root.resolve(strict=True)) as scratch:
        directory = Path(scratch) / "signed"
        directory.mkdir()
        command("gh", "run", "download", str(args.run_id), "-R", SIGNER,
                "-n", "starlit-android-signed", "-D", str(directory))
        manifest = verify_manifest(directory, version)
        require((directory / "SOURCE-COMMIT.txt").read_text(encoding="utf-8").strip() == args.source_sha,
                "Signed artifact source revision mismatch")
        expected_notes = Path(scratch) / "expected-notes.md"
        command("node", ".github/release-notes.mjs", "extract", "docs/RELEASE-NOTES.md",
                args.tag, str(expected_notes))
        require(expected_notes.read_bytes() == (directory / "RELEASE-NOTES.md").read_bytes(),
                "Signed artifact release notes differ from the source")
        command("gh", "release", "download", "v1.34.0", "-R", SIGNER, "-p", LEGACY_NAME, "-D", scratch)
        verify_packages(directory, Path(scratch) / LEGACY_NAME, args.build_tools.resolve(strict=True), version, code)
        print(f"Verified four signed APKs for {args.tag} from {args.source_sha}")
        if args.publish:
            publish(args, directory, manifest)


if __name__ == "__main__":
    main()
