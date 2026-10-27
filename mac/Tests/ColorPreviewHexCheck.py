"""Verify color-preview hex normalization matches clipboard color detection."""
from pathlib import Path
import subprocess
import tempfile

source = (Path(__file__).parents[1] / "Airclip/Views/MainWindowView.swift").read_text()
start = source.index("enum ColorPreviewHex")
end = source.index("\nprivate struct PreviewContent", start)
helper = "import Foundation\n\n" + source[start:end]
harness = helper + r'''
precondition(ColorPreviewHex.normalized("2A5412") == "2A5412")
precondition(ColorPreviewHex.normalized("#2a5412") == "2A5412")
precondition(ColorPreviewHex.normalized("#ABC") == "AABBCC")
precondition(ColorPreviewHex.normalized("#ABCF") == "AABBCCFF")
precondition(ColorPreviewHex.normalized("01963827915") == nil)
precondition(ColorPreviewHex.normalized("not-a-color") == nil)
'''

with tempfile.TemporaryDirectory(prefix="airclip-color-preview-") as folder:
    swift = Path(folder) / "check.swift"
    swift.write_text(helper + harness[len(helper):])
    subprocess.run(["xcrun", "swift", str(swift)], check=True)
