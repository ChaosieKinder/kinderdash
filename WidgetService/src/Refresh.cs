namespace WidgetService;

/// <summary>Last good value from one source, with when it was fetched and when the next one is due.</summary>
public sealed class Cached<T> where T : class
{
    /// <summary>Room for a few failed retries before an overdue value is called stale.</summary>
    public static readonly TimeSpan Grace = TimeSpan.FromMinutes(5);

    private sealed record Entry(T Value, DateTimeOffset Due);
    private volatile Entry? _entry;

    public T? Value => _entry?.Value;

    public void Set(T value, DateTimeOffset nextDue) => _entry = new Entry(value, nextDue);

    public bool IsStale(DateTimeOffset now) => _entry is { } e && now > e.Due + Grace;
}

public sealed class WidgetCache
{
    public Cached<ScheduleData> Schedule { get; } = new();
    public Cached<IReadOnlyList<StorageVolume>> Storage { get; } = new();
    public Cached<ServicesData> Services { get; } = new();
}

public static class PollIntervals
{
    public static readonly TimeSpan Schedule = TimeSpan.FromMinutes(10);
    public static readonly TimeSpan ScheduleWhileDownloading = TimeSpan.FromMinutes(1);
    public static readonly TimeSpan Storage = TimeSpan.FromHours(6);
    public static readonly TimeSpan Services = TimeSpan.FromMinutes(1);

    /// <summary>Without this, one failure at startup would leave storage empty for six hours.</summary>
    public static readonly TimeSpan Retry = TimeSpan.FromMinutes(1);

    public static TimeSpan For(ScheduleData data) =>
        data.DownloadInProgress ? ScheduleWhileDownloading : Schedule;
}

/// <summary>
/// Polls each source in its own loop, starting at startup, so a request from the phone never waits on
/// one and a slow or broken source can't hold up the others.
/// </summary>
public sealed class RefreshService(
    WidgetCache cache,
    SonarrClient sonarr,
    PrometheusClient prometheus,
    KomodoClient komodo,
    TimeProvider clock,
    ILogger<RefreshService> logger) : BackgroundService
{
    protected override Task ExecuteAsync(CancellationToken stoppingToken) => Task.WhenAll(
        Poll("Schedule", cache.Schedule, sonarr.FetchAsync, PollIntervals.For, stoppingToken),
        Poll("Storage", cache.Storage, prometheus.FetchAsync, _ => PollIntervals.Storage, stoppingToken),
        Poll("Services", cache.Services, komodo.FetchAsync, _ => PollIntervals.Services, stoppingToken));

    private Task Poll<T>(
        string name, Cached<T> target, Func<CancellationToken, Task<T>> fetch, Func<T, TimeSpan> interval,
        CancellationToken ct) where T : class =>
        Poller.RunAsync(name, target, fetch, interval, clock, (wait, token) => Task.Delay(wait, clock, token), logger, ct);
}

public static class Poller
{
    /// <param name="interval">Time until the next poll, chosen from the value just fetched.</param>
    public static async Task RunAsync<T>(
        string name,
        Cached<T> target,
        Func<CancellationToken, Task<T>> fetch,
        Func<T, TimeSpan> interval,
        TimeProvider clock,
        Func<TimeSpan, CancellationToken, Task> delay,
        ILogger logger,
        CancellationToken ct) where T : class
    {
        try
        {
            while (true)
            {
                var wait = PollIntervals.Retry;
                try
                {
                    var value = await fetch(ct);
                    wait = interval(value);
                    target.Set(value, clock.GetUtcNow() + wait);
                }
                catch (Exception error) when (!ct.IsCancellationRequested)
                {
                    logger.LogWarning("{Source} refresh failed: {Message}", name, error.Message);
                }
                await delay(wait, ct);
            }
        }
        catch (Exception) when (ct.IsCancellationRequested)
        {
            // Shutting down.
        }
    }
}
