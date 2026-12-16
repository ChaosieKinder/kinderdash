namespace WidgetService;

/// <summary>
/// Everything the widget draws. A section is null until its source has answered once; after that the
/// last good data is kept and flagged <c>stale</c> when refreshing stops working.
/// </summary>
public sealed record WidgetPayload(
    string Title,
    long GeneratedAt,
    ScheduleSection? Schedule,
    StorageSection? Storage,
    ServicesSection? Services);

public sealed record ScheduleSection(bool Stale, IReadOnlyList<ScheduleDay> Days);

public sealed record ScheduleDay(DateOnly Date, IReadOnlyList<ScheduleEntry> Entries);

/// <summary>One series on one day, so a season drop is one line rather than eight.</summary>
public sealed record ScheduleEntry(
    string Title,
    long AirsAt,
    int Total,
    int Downloaded,
    EntryState State);

public enum EntryState
{
    Upcoming,
    /// <summary>Broadcast, but nothing has been grabbed yet.</summary>
    Aired,
    Downloading,
    Downloaded
}

public sealed record StorageSection(bool Stale, IReadOnlyList<StorageVolume> Volumes);

public sealed record StorageVolume(string Name, long UsedBytes, long TotalBytes);

/// <param name="Problems">Containers that should be running and healthy but aren't.</param>
/// <param name="HostsDown">
/// Hosts Komodo can't reach. Their containers are missing from the counts, not counted as stopped,
/// so a client must not read running == total as healthy while this is non-empty.
/// </param>
public sealed record ServicesSection(
    bool Stale,
    int Running,
    int Total,
    IReadOnlyList<string> Problems,
    IReadOnlyList<string> HostsDown);
