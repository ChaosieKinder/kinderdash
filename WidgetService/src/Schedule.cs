using System.Text.Json.Serialization;
using Microsoft.Extensions.Options;

namespace WidgetService;

public sealed record Episode(int Id, string Series, DateTimeOffset AirsAt, bool HasFile);

/// <param name="DownloadInProgress">Something is downloading or importing, so this will change soon.</param>
public sealed record ScheduleData(
    IReadOnlyList<Episode> Episodes, IReadOnlySet<int> QueuedEpisodeIds, bool DownloadInProgress = false);

public sealed class SonarrClient(HttpClient http, IOptions<SonarrOptions> options, TimeProvider clock)
{
    public async Task<ScheduleData> FetchAsync(CancellationToken ct)
    {
        var today = DateOnly.FromDateTime(clock.GetUtcNow().UtcDateTime);
        // Sonarr reads these as UTC dates. One spare day each side covers the local-time window, and
        // a second one at the end keeps it covered if midnight passes while this data is cached.
        var start = today.AddDays(-ScheduleBuilder.DaysBefore - 1);
        var end = today.AddDays(ScheduleBuilder.DaysAfter + 2);

        // Queue first: an import finishing between the two calls then shows as downloaded, rather than
        // as missing from both.
        var queue = (await GetAsync<SonarrQueue>("api/v3/queue?pageSize=500", ct)).Records;
        var calendar = await GetAsync<List<SonarrEpisode>>(
            $"api/v3/calendar?start={start:yyyy-MM-dd}&end={end:yyyy-MM-dd}&includeSeries=true&unmonitored=false", ct);

        var episodes = calendar
            .Where(e => e.AirDateUtc is not null)
            .Select(e => new Episode(e.Id, e.Series?.Title ?? e.Title ?? "Unknown", e.AirDateUtc!.Value, e.HasFile))
            .ToList();
        var queued = queue
            .Where(r => r.EpisodeId is not null)
            .Select(r => r.EpisodeId!.Value)
            .ToHashSet();
        return new ScheduleData(episodes, queued, queue.Any(r => r.InProgress));
    }

    private async Task<T> GetAsync<T>(string path, CancellationToken ct)
    {
        using var request = new HttpRequestMessage(HttpMethod.Get, Upstream.Combine(options.Value.Url, path));
        request.Headers.Add("X-Api-Key", options.Value.ApiKey);
        return await Upstream.SendAsync<T>(http, request, ct);
    }

    private sealed record SonarrEpisode(
        int Id, string? Title, DateTimeOffset? AirDateUtc, bool HasFile, SonarrSeries? Series);
    private sealed record SonarrSeries(string Title);
    private sealed record SonarrQueue([property: JsonRequired] List<SonarrQueueRecord> Records);
    private sealed record SonarrQueueRecord(
        int? EpisodeId, string? Status, string? TrackedDownloadState, string? TrackedDownloadStatus)
    {
        /// <summary>
        /// Leaves out paused and failed items, and imports waiting for someone to step in. Those can sit
        /// in the queue for days.
        /// </summary>
        public bool InProgress =>
            Is(Status, "downloading") ||
            (Is(TrackedDownloadState, "importPending") || Is(TrackedDownloadState, "importing"))
            && Is(TrackedDownloadStatus, "ok");

        private static bool Is(string? value, string expected) =>
            string.Equals(value, expected, StringComparison.OrdinalIgnoreCase);
    }
}

public static class ScheduleBuilder
{
    /// <summary>Yesterday is included to answer "did last night's episode land?".</summary>
    public const int DaysBefore = 1;
    public const int DaysAfter = 5;

    /// <summary>
    /// Run per request, not per refresh, so the week rolls over at midnight and "upcoming" turns into
    /// "aired" on time even while the underlying data is cached.
    /// </summary>
    public static IReadOnlyList<ScheduleDay> Build(ScheduleData data, DateTimeOffset now, TimeZoneInfo zone)
    {
        var today = LocalDate(now, zone);
        var byDate = data.Episodes.ToLookup(e => LocalDate(e.AirsAt, zone));

        return Enumerable.Range(-DaysBefore, DaysBefore + DaysAfter + 1)
            .Select(today.AddDays)
            .Select(date => new ScheduleDay(date, byDate[date]
                .GroupBy(e => e.Series)
                .Select(g => ToEntry(g.Key, g.ToList(), data.QueuedEpisodeIds, now))
                .OrderBy(e => e.AirsAt).ThenBy(e => e.Title, StringComparer.OrdinalIgnoreCase)
                .ToList()))
            .ToList();
    }

    private static ScheduleEntry ToEntry(
        string series, List<Episode> episodes, IReadOnlySet<int> queued, DateTimeOffset now)
    {
        var pending = episodes.Where(e => !e.HasFile).ToList();
        var state = pending.Count == 0 ? EntryState.Downloaded
            : pending.Any(e => queued.Contains(e.Id)) ? EntryState.Downloading
            : pending.Any(e => e.AirsAt <= now) ? EntryState.Aired
            : EntryState.Upcoming;

        return new ScheduleEntry(
            series,
            episodes.Min(e => e.AirsAt).ToUnixTimeMilliseconds(),
            episodes.Count,
            episodes.Count - pending.Count,
            state);
    }

    private static DateOnly LocalDate(DateTimeOffset instant, TimeZoneInfo zone) =>
        DateOnly.FromDateTime(TimeZoneInfo.ConvertTime(instant, zone).DateTime);
}
