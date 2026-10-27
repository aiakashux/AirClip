"""Verify clearing history only prunes managed downloads no longer referenced."""
from pathlib import Path
import subprocess
import tempfile

source = (Path(__file__).parents[1] / "Airclip/Core/SyncEngine.swift").read_text()
start = source.index("enum ManagedDownloadPrunePolicy")
end = source.index("\n@MainActor\nfinal class DownloadLocationStore", start)
policy = source[start:end]
harness = policy + r'''
precondition(ManagedDownloadPrunePolicy.idsToRemove(
    trackedIDs: ["removed", "retained", "orphaned"],
    retainedIDs: ["retained"]
) == ["orphaned", "removed"])
precondition(ManagedDownloadPrunePolicy.idsToRemove(
    trackedIDs: ["one", "two"], retainedIDs: ["one", "two"]
).isEmpty)
'''
with tempfile.TemporaryDirectory(prefix="airclip-download-prune-") as folder:
    swift = Path(folder) / "check.swift"
    swift.write_text(harness)
    subprocess.run(["xcrun", "swift", str(swift)], check=True)
