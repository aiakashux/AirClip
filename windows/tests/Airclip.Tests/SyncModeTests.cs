using Airclip.Core;
using Xunit;

namespace Airclip.Tests;

public sealed class SyncModeTests
{
    [Theory]
    [InlineData("auto", true, true)]
    [InlineData("manualOnly", false, true)]
    [InlineData("paused", false, false)]
    public void ModesMatchMacCaptureAndConnectionBehavior(string stored, bool captures, bool connects)
    {
        var mode = SyncModePolicy.FromStoredValue(stored);
        Assert.Equal(captures, mode.AllowsAutomaticCapture());
        Assert.Equal(connects, mode.AllowsOutboundSync());
        Assert.Equal(connects, mode.KeepsLanServiceRunning());
        Assert.Equal(stored, mode.ToStoredValue());
    }

    [Theory]
    [InlineData(null)]
    [InlineData("unknown")]
    public void MissingOrUnknownModeUsesMacDefault(string? value) =>
        Assert.Equal(SyncMode.Automatic, SyncModePolicy.FromStoredValue(value));
}
