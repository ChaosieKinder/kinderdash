using System.Net.Http.Json;

namespace WidgetService;

internal static class Upstream
{
    public static Uri Combine(string baseUrl, string path) => new($"{baseUrl.TrimEnd('/')}/{path}");

    public static async Task<T> SendAsync<T>(HttpClient http, HttpRequestMessage request, CancellationToken ct)
    {
        using var response = await http.SendAsync(request, ct);
        response.EnsureSuccessStatusCode();
        return await response.Content.ReadFromJsonAsync<T>(ct)
            ?? throw new InvalidOperationException($"Empty response from {request.RequestUri?.Host}");
    }
}
