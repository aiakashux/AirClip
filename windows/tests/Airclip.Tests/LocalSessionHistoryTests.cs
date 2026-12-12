using Airclip.Core;
using Xunit;

namespace Airclip.Tests;

public sealed class LocalSessionHistoryTests
{
    [Fact]
    public void RepeatedCapturePromotesExistingItemWithoutChangingCopyText()
    {
        var history = new LocalSessionHistory();
        var original = history.Add("  ঢাকা 💻\r\n");
        history.Add("second");
        Assert.Same(original, history.Add("  ঢাকা 💻\r\n"));
        Assert.Equal(2, history.Items.Count);
        Assert.Equal("  ঢাকা 💻\r\n", history.Items[0].Text);
    }

    [Fact]
    public void TrimsOldestAndDoesNotCollectEmptyClipboard()
    {
        var history = new LocalSessionHistory();
        Assert.Null(history.Add(" \r\n"));
        for (var i = 0; i <= LocalSessionHistory.Capacity; i++) history.Add(i.ToString());
        Assert.Equal(LocalSessionHistory.Capacity, history.Items.Count);
        Assert.Equal("500", history.Items[0].Text);
        Assert.Equal("1", history.Items[^1].Text);
        history.Clear();
        Assert.Empty(history.Items);
    }
}
