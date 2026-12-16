using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.Json.Serialization;
using Microsoft.Extensions.Options;
using WidgetService;

var builder = WebApplication.CreateBuilder(args);

builder.Services.AddOptions<WidgetOptions>().BindConfiguration("Widget").ValidateDataAnnotations()
    .Validate(o => TimeZoneInfo.TryFindSystemTimeZoneById(o.TimeZone, out _), "Widget:TimeZone is not a known time zone")
    .ValidateOnStart();
builder.Services.AddOptions<SonarrOptions>().BindConfiguration("Sonarr").ValidateDataAnnotations().ValidateOnStart();
builder.Services.AddOptions<KomodoOptions>().BindConfiguration("Komodo").ValidateDataAnnotations().ValidateOnStart();
builder.Services.AddOptions<StorageOptions>().BindConfiguration("Storage").ValidateDataAnnotations().ValidateOnStart();

builder.Services.ConfigureHttpJsonOptions(o =>
    o.SerializerOptions.Converters.Add(new JsonStringEnumConverter(JsonNamingPolicy.CamelCase)));
builder.Services.ConfigureHttpClientDefaults(http =>
    http.ConfigureHttpClient(client => client.Timeout = TimeSpan.FromSeconds(20)));

builder.Services.AddHttpClient<SonarrClient>();
builder.Services.AddHttpClient<PrometheusClient>();
builder.Services.AddHttpClient<KomodoClient>();
builder.Services.AddSingleton(TimeProvider.System);
builder.Services.AddSingleton<WidgetCache>();
builder.Services.AddHostedService<RefreshService>();

var app = builder.Build();

app.MapGet("/healthz", () => Results.Text("ok"));

app.MapGet("/api/widget", (HttpContext context, WidgetCache cache, IOptions<WidgetOptions> options, TimeProvider clock) =>
{
    context.Response.Headers.CacheControl = "no-store";
    var now = clock.GetUtcNow();
    var zone = TimeZoneInfo.FindSystemTimeZoneById(options.Value.TimeZone);

    return new WidgetPayload(
        options.Value.Title,
        now.ToUnixTimeMilliseconds(),
        cache.Schedule.Value is { } schedule
            ? new ScheduleSection(cache.Schedule.IsStale(now), ScheduleBuilder.Build(schedule, now, zone)) : null,
        cache.Storage.Value is { } storage
            ? new StorageSection(cache.Storage.IsStale(now), storage) : null,
        cache.Services.Value is { } s
            ? new ServicesSection(cache.Services.IsStale(now), s.Running, s.Total, s.Problems, s.HostsDown) : null);
}).AddEndpointFilter(async (context, next) =>
{
    var expected = context.HttpContext.RequestServices.GetRequiredService<IOptions<WidgetOptions>>().Value.Token;
    var supplied = context.HttpContext.Request.Headers.Authorization.ToString();
    return CryptographicOperations.FixedTimeEquals(
        SHA256.HashData(Encoding.UTF8.GetBytes(supplied)),
        SHA256.HashData(Encoding.UTF8.GetBytes($"Bearer {expected}")))
        ? await next(context)
        : Results.Unauthorized();
});

app.Run();

public partial class Program;
