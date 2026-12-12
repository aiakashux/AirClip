namespace Airclip.Core;

/// <summary>Temporary local-only history for the first Windows shell milestone.</summary>
/// <remarks>Not the sync history store. Persistence and remote merging are a later milestone.</remarks>
public sealed class LocalSessionHistory
{
    public const int Capacity = 500;
    private readonly List<LocalTextClip> items = [];
    public IReadOnlyList<LocalTextClip> Items => items.AsReadOnly();

    public LocalTextClip? Add(string text)
    {
        if (string.IsNullOrWhiteSpace(text)) return null;
        // Keep the original text intact for Copy, including leading/trailing whitespace.
        var existing = items.Find(item => item.Text == text);
        if (existing is not null) items.Remove(existing);
        var clip = existing ?? new LocalTextClip(text);
        items.Insert(0, clip);
        if (items.Count > Capacity) items.RemoveAt(items.Count - 1);
        return clip;
    }

    public void Remove(LocalTextClip clip) => items.Remove(clip);
    public void Clear() => items.Clear();
}

public sealed class LocalTextClip(string text)
{
    public Guid Id { get; } = Guid.NewGuid();
    public string Text { get; } = text;
    public string Preview => Text.Length > 120 ? Text[..120] + "…" : Text;
}
