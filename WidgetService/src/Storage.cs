using System.Globalization;
using System.Text.Json;
using Microsoft.Extensions.Options;

namespace WidgetService;

public sealed class PrometheusClient(HttpClient http, IOptions<StorageOptions> options)
{
    public async Task<IReadOnlyList<StorageVolume>> FetchAsync(CancellationToken ct) =>
        await Task.WhenAll(options.Value.Volumes.Select(async volume =>
        {
            var total = QueryAsync(volume.TotalQuery, ct);
            var free = QueryAsync(volume.FreeQuery, ct);
            await Task.WhenAll(total, free);
            return new StorageVolume(volume.Name, Math.Max(0, await total - await free), await total);
        }));

    private async Task<long> QueryAsync(string query, CancellationToken ct)
    {
        using var request = new HttpRequestMessage(HttpMethod.Get, Upstream.Combine(
            options.Value.PrometheusUrl, $"api/v1/query?query={Uri.EscapeDataString(query)}"));
        var response = await Upstream.SendAsync<JsonElement>(http, request, ct);

        var result = response.GetProperty("data").GetProperty("result");
        // Zero series means the exporter is down; several means the query is ambiguous. Neither has
        // an honest single answer, so fail and keep the last good figure.
        if (result.GetArrayLength() != 1)
            throw new InvalidOperationException(
                $"Expected one series, got {result.GetArrayLength()}, for query: {query}");

        var value = result[0].GetProperty("value")[1].GetString()!;
        return (long)double.Parse(value, CultureInfo.InvariantCulture);
    }
}
