using System.Net;
using System.Text;
using Microsoft.Extensions.Logging.Abstractions;
using Microsoft.Extensions.Options;

namespace WidgetService.Tests;

public class PollingTests
{
    /// <summary>Runs one poll per result (null fails) and returns the waits between them.</summary>
    private static async Task<List<TimeSpan>> WaitsAsync(Cached<string> cache, params string?[] results)
    {
        using var stop = new CancellationTokenSource();
        var waits = new List<TimeSpan>();
        var next = 0;
        await Poller.RunAsync("Test", cache,
            _ => results[next++] is { } value ? Task.FromResult(value) : throw new HttpRequestException("down"),
            _ => TimeSpan.FromHours(6),
            TimeProvider.System,
            (wait, ct) =>
            {
                waits.Add(wait);
                if (next == results.Length) stop.Cancel();
                return Task.Delay(0, ct);
            },
            NullLogger.Instance, stop.Token);
        return waits;
    }

    [Fact]
    public async Task A_failure_is_retried_soon_and_keeps_the_last_value()
    {
        var cache = new Cached<string>();
        var waits = await WaitsAsync(cache, null, "first", null);

        Assert.Equal([PollIntervals.Retry, TimeSpan.FromHours(6), PollIntervals.Retry], waits);
        Assert.Equal("first", cache.Value);
    }

    [Fact]
    public void A_value_is_stale_only_once_its_next_poll_is_overdue()
    {
        var due = new DateTimeOffset(2030, 1, 2, 12, 0, 0, TimeSpan.Zero);
        var cache = new Cached<string>();
        Assert.False(cache.IsStale(due));

        cache.Set("value", due);
        Assert.False(cache.IsStale(due + Cached<string>.Grace));
        Assert.True(cache.IsStale(due + Cached<string>.Grace + TimeSpan.FromSeconds(1)));
    }

    private sealed class FakeSonarr(string queue) : HttpMessageHandler
    {
        public List<string> Paths { get; } = [];

        protected override Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken ct)
        {
            Paths.Add(request.RequestUri!.AbsolutePath);
            var json = request.RequestUri.AbsolutePath.EndsWith("queue") ? queue : "[]";
            return Task.FromResult(new HttpResponseMessage(HttpStatusCode.OK)
            {
                Content = new StringContent(json, Encoding.UTF8, "application/json")
            });
        }
    }

    [Theory]
    [InlineData("""{"status":"downloading","trackedDownloadState":"downloading","trackedDownloadStatus":"ok"}""", 1)]
    [InlineData("""{"status":"completed","trackedDownloadState":"importPending","trackedDownloadStatus":"ok"}""", 1)]
    [InlineData("""{"status":"completed","trackedDownloadState":"importPending","trackedDownloadStatus":"warning"}""", 10)]
    [InlineData("""{"status":"paused","trackedDownloadState":"downloading","trackedDownloadStatus":"ok"}""", 10)]
    [InlineData("", 10)]
    public async Task Sonarr_is_polled_faster_only_while_something_is_downloading(string record, int minutes)
    {
        var sonarr = new FakeSonarr($$"""{"records":[{{record}}]}""");
        var client = new SonarrClient(new HttpClient(sonarr),
            Options.Create(new SonarrOptions { Url = "http://sonarr.test", ApiKey = "k" }), TimeProvider.System);

        var data = await client.FetchAsync(CancellationToken.None);

        Assert.Equal(TimeSpan.FromMinutes(minutes), PollIntervals.For(data));
        Assert.Equal(["/api/v3/queue", "/api/v3/calendar"], sonarr.Paths);
    }
}
