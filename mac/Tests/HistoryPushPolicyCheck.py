"""Exercise the production history push throttle and image size bound."""
from pathlib import Path
import subprocess


source = (Path(__file__).parents[1] / "Airclip/Core/PeerConnection.swift").read_text()
start = source.index("enum HistoryPushPolicy")
end = source.index("\nprivate struct HistoryTransferSnapshot", start)
policy = source[start:end]
harness = "import Foundation\n" + policy + r'''
precondition(HistoryPushPolicy.shouldStart(now: 100, lastStartedAt: nil))
precondition(!HistoryPushPolicy.shouldStart(now: 101, lastStartedAt: 100))
precondition(HistoryPushPolicy.shouldStart(now: 131, lastStartedAt: 100))
precondition(HistoryPushPolicy.canInlineImage(HistoryPushPolicy.maxInlineImageBytes))
precondition(!HistoryPushPolicy.canInlineImage(HistoryPushPolicy.maxInlineImageBytes + 1))
'''
subprocess.run(["xcrun", "swift", "-"], input=harness, text=True, check=True)
