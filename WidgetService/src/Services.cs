using System.Net.Http.Json;
using Microsoft.Extensions.Options;

namespace WidgetService;

public sealed record ServicesData(
    int Running, int Total, IReadOnlyList<string> Problems, IReadOnlyList<string> HostsDown);

public sealed record KomodoContainer(string Name, string State, string? Health);

public sealed record KomodoServer(string Name, KomodoServerInfo Info);

public sealed record KomodoServerInfo(string State);

public sealed class KomodoClient(HttpClient http, IOptions<KomodoOptions> options)
{
    public async Task<ServicesData> FetchAsync(CancellationToken ct)
    {
        // Both lists are paginated, 50 by default. limit 0 is "everything".
        var containers = ReadAsync<List<KomodoContainer>>("ListAllDockerContainers", ct);
        var servers = ReadAsync<List<KomodoServer>>("ListServers", ct);
        await Task.WhenAll(containers, servers);
        return Summarise(await containers, await servers, options.Value.IgnoredContainers);
    }

    public static ServicesData Summarise(
        IEnumerable<KomodoContainer> containers, IEnumerable<KomodoServer> servers, IEnumerable<string> ignored)
    {
        var skip = ignored.ToHashSet(StringComparer.OrdinalIgnoreCase);
        var expected = containers.Where(c => !skip.Contains(c.Name)).ToList();
        var problems = expected
            .Where(c => c.State != "running" || c.Health == "unhealthy")
            .Select(c => c.Name)
            .Order(StringComparer.OrdinalIgnoreCase)
            .ToList();
        // Komodo omits an unreachable server's containers entirely, so the counts alone would read
        // as all-good with half the homelab down.
        var hostsDown = servers
            .Where(s => s.Info.State == "NotOk")
            .Select(s => s.Name)
            .Order(StringComparer.OrdinalIgnoreCase)
            .ToList();
        return new ServicesData(expected.Count - problems.Count, expected.Count, problems, hostsDown);
    }

    private async Task<T> ReadAsync<T>(string operation, CancellationToken ct)
    {
        using var request = new HttpRequestMessage(
            HttpMethod.Post, Upstream.Combine(options.Value.Url, $"read/{operation}"))
        {
            Content = JsonContent.Create(new { limit = 0 })
        };
        request.Headers.Add("X-Api-Key", options.Value.ApiKey);
        request.Headers.Add("X-Api-Secret", options.Value.ApiSecret);
        return await Upstream.SendAsync<T>(http, request, ct);
    }
}
