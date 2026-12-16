using System.Net;
using System.Text;
using System.Text.Json;
using Microsoft.AspNetCore.Hosting;
using Microsoft.AspNetCore.Mvc.Testing;
using Microsoft.AspNetCore.TestHost;
using Microsoft.Extensions.DependencyInjection;
using Microsoft.Extensions.Http;

namespace WidgetService.Tests;

public class WidgetEndpointTests
{
    private const string Token = "test-token-test-token-test-token-00";

    private sealed class FakeUpstream(bool komodoDown) : HttpMessageHandler
    {
        protected override Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken ct)
        {
            var url = request.RequestUri!;
            if (url.Host == "komodo.test" && komodoDown)
                return Task.FromResult(new HttpResponseMessage(HttpStatusCode.BadGateway));

            var json = (url.Host, url.AbsolutePath) switch
            {
                ("sonarr.test", "/api/v3/calendar") =>
                    $$$"""[{"id":1,"title":"Ep","hasFile":false,"airDateUtc":"{{{DateTime.UtcNow:yyyy-MM-ddTHH:mm:ssZ}}}","series":{"title":"Show"}}]""",
                ("sonarr.test", "/api/v3/queue") => """{"records":[{"episodeId":1},{"id":5}]}""",
                ("prometheus.test", _) =>
                    $$$"""{"status":"success","data":{"resultType":"vector","result":[{"metric":{},"value":[1.5,"{{{(url.Query.Contains("total") ? "1000" : "2.5e+02")}}}"]}]}}""",
                ("komodo.test", "/read/ListAllDockerContainers") =>
                    """[{"name":"web","state":"running","health":"healthy","server_id":"x"},{"name":"job","state":"exited","health":"none"}]""",
                ("komodo.test", "/read/ListServers") => """[{"id":"x","name":"host-a","info":{"state":"Ok"}}]""",
                _ => throw new InvalidOperationException($"Unexpected request: {url}")
            };
            return Task.FromResult(new HttpResponseMessage(HttpStatusCode.OK)
            {
                Content = new StringContent(json, Encoding.UTF8, "application/json")
            });
        }
    }

    private static WebApplicationFactory<Program> App(bool komodoDown = false, string token = Token) =>
        new WebApplicationFactory<Program>().WithWebHostBuilder(web =>
        {
            web.UseSetting("Widget:Title", "example.test");
            web.UseSetting("Widget:Token", token);
            web.UseSetting("Sonarr:Url", "http://sonarr.test/");
            web.UseSetting("Sonarr:ApiKey", "k");
            web.UseSetting("Komodo:Url", "http://komodo.test");
            web.UseSetting("Komodo:ApiKey", "k");
            web.UseSetting("Komodo:ApiSecret", "s");
            web.UseSetting("Komodo:IgnoredContainers:0", "job");
            web.UseSetting("Storage:PrometheusUrl", "http://prometheus.test");
            web.UseSetting("Storage:Volumes:0:Name", "Media");
            web.UseSetting("Storage:Volumes:0:TotalQuery", "total");
            web.UseSetting("Storage:Volumes:0:FreeQuery", "free");
            web.ConfigureTestServices(services => services.ConfigureAll<HttpClientFactoryOptions>(o =>
                o.HttpMessageHandlerBuilderActions.Add(b => b.PrimaryHandler = new FakeUpstream(komodoDown))));
        });

    private static async Task<JsonElement> GetWidgetAsync(HttpClient client, Func<JsonElement, bool> ready)
    {
        client.DefaultRequestHeaders.Authorization = new("Bearer", Token);
        for (var attempt = 0; attempt < 100; attempt++)
        {
            var body = JsonDocument.Parse(await client.GetStringAsync("/api/widget")).RootElement;
            if (ready(body)) return body;
            await Task.Delay(20);
        }
        throw new TimeoutException("Sections never loaded");
    }

    private static bool Has(JsonElement body, string section) =>
        body.GetProperty(section).ValueKind == JsonValueKind.Object;

    [Fact]
    public async Task Returns_every_section()
    {
        await using var app = App();
        var body = await GetWidgetAsync(app.CreateClient(),
            b => Has(b, "schedule") && Has(b, "storage") && Has(b, "services"));

        Assert.Equal("example.test", body.GetProperty("title").GetString());
        var entry = body.GetProperty("schedule").GetProperty("days").EnumerateArray()
            .SelectMany(d => d.GetProperty("entries").EnumerateArray()).Single();
        Assert.Equal("Show", entry.GetProperty("title").GetString());
        Assert.Equal("downloading", entry.GetProperty("state").GetString());
        var volume = body.GetProperty("storage").GetProperty("volumes")[0];
        Assert.Equal(750, volume.GetProperty("usedBytes").GetInt64());
        Assert.Equal(1000, volume.GetProperty("totalBytes").GetInt64());
        Assert.Equal(1, body.GetProperty("services").GetProperty("total").GetInt32());
    }

    [Fact]
    public async Task One_failing_source_leaves_the_others_intact()
    {
        await using var app = App(komodoDown: true);
        var body = await GetWidgetAsync(app.CreateClient(), b => Has(b, "schedule") && Has(b, "storage"));
        Assert.False(Has(body, "services"));
    }

    [Theory]
    [InlineData(null)]
    [InlineData("Bearer wrong")]
    [InlineData(Token)]
    public async Task Rejects_a_missing_or_wrong_token(string? header)
    {
        await using var app = App();
        var request = new HttpRequestMessage(HttpMethod.Get, "/api/widget");
        if (header is not null) request.Headers.TryAddWithoutValidation("Authorization", header);
        Assert.Equal(HttpStatusCode.Unauthorized, (await app.CreateClient().SendAsync(request)).StatusCode);
    }

    [Fact]
    public void Refuses_to_start_without_a_token()
    {
        using var app = App(token: "");
        Assert.ThrowsAny<Exception>(() => app.CreateClient());
    }
}
