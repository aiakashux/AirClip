namespace Airclip.Core;

public enum SyncMode { Automatic, ManualOnly, Paused }

public static class SyncModePolicy
{
    public static bool AllowsAutomaticCapture(this SyncMode mode) => mode == SyncMode.Automatic;
    public static bool AllowsOutboundSync(this SyncMode mode) => mode is SyncMode.Automatic or SyncMode.ManualOnly;
    public static bool KeepsLanServiceRunning(this SyncMode mode) => mode.AllowsOutboundSync();

    public static string ToStoredValue(this SyncMode mode) => mode switch
    {
        SyncMode.Automatic => "auto",
        SyncMode.ManualOnly => "manualOnly",
        SyncMode.Paused => "paused",
        _ => throw new ArgumentOutOfRangeException(nameof(mode))
    };

    public static SyncMode FromStoredValue(string? value) => value switch
    {
        "manualOnly" => SyncMode.ManualOnly,
        "paused" => SyncMode.Paused,
        _ => SyncMode.Automatic
    };
}
