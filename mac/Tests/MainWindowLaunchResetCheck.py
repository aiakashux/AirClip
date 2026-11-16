"""Verify reopening the main app resets its page and home search state."""
from pathlib import Path

root = Path(__file__).parents[1]
main_view = (root / "AirClip/Views/MainWindowView.swift").read_text()
status_bar = (root / "AirClip/MenuBar/StatusBarController.swift").read_text()

workspace = main_view.split("private struct ClipboardWorkspace:", 1)[1]
workspace = workspace.split("\nprivate struct ", 1)[0]

assert ".onReceive(NotificationCenter.default.publisher(for: .openHomeTab))" in workspace
home_reset = workspace.split(".onReceive(NotificationCenter.default.publisher(for: .openHomeTab))", 1)[1].split(".onReceive(", 1)[0]
assert "searchQuery = \"\"" in home_reset
assert "selectedTypeFilter = .all" in home_reset
assert "filtersVisible = false" in home_reset
assert "searchFocused = false" in home_reset

present = status_bar.split("private func presentMainWindow()", 1)[1].split("private func installMainWindowTitlebarSeparator", 1)[0]
assert "NotificationCenter.default.post(name: .openHomeTab, object: nil)" in present
