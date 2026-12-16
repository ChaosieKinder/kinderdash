using System.ComponentModel.DataAnnotations;

namespace WidgetService;

public sealed class WidgetOptions
{
    public string Title { get; init; } = "Homelab";

    /// <summary>Bearer token the phone sends. The service refuses to start without one.</summary>
    [Required, MinLength(32)]
    public string Token { get; init; } = "";

    /// <summary>Decides which day an episode belongs to.</summary>
    [Required]
    public string TimeZone { get; init; } = "UTC";
}

public sealed class SonarrOptions
{
    [Required, Url] public string Url { get; init; } = "";
    [Required] public string ApiKey { get; init; } = "";
}

public sealed class KomodoOptions
{
    [Required, Url] public string Url { get; init; } = "";
    [Required] public string ApiKey { get; init; } = "";
    [Required] public string ApiSecret { get; init; } = "";

    /// <summary>Containers that are normally stopped, such as scheduled one-shots.</summary>
    public string[] IgnoredContainers { get; init; } = [];
}

public sealed class StorageOptions
{
    [Required, Url] public string PrometheusUrl { get; init; } = "";

    [Required, MinLength(1)]
    public VolumeOptions[] Volumes { get; init; } = [];
}

/// <summary>Both queries are PromQL returning a single value in bytes.</summary>
public sealed class VolumeOptions
{
    public string Name { get; init; } = "";
    public string TotalQuery { get; init; } = "";
    public string FreeQuery { get; init; } = "";
}
