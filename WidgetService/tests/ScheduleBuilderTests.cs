namespace WidgetService.Tests;

public class ScheduleBuilderTests
{
    private static readonly TimeZoneInfo Chicago = TimeZoneInfo.FindSystemTimeZoneById("America/Chicago");
    // Wednesday noon in Chicago.
    private static readonly DateTimeOffset Now = new(2030, 1, 16, 18, 0, 0, TimeSpan.Zero);

    private static Episode Ep(int id, string series, string airsAt, bool hasFile = false) =>
        new(id, series, DateTimeOffset.Parse(airsAt), hasFile);

    private static IReadOnlyList<ScheduleDay> Build(IReadOnlyList<Episode> episodes, params int[] queued) =>
        ScheduleBuilder.Build(new ScheduleData(episodes, queued.ToHashSet()), Now, Chicago);

    [Fact]
    public void Covers_yesterday_through_five_days_ahead()
    {
        var days = Build([]);
        Assert.Equal(7, days.Count);
        Assert.Equal(new DateOnly(2030, 1, 15), days[0].Date);
        Assert.Equal(new DateOnly(2030, 1, 21), days[^1].Date);
    }

    [Fact]
    public void Late_evening_episode_lands_on_its_local_day()
    {
        // 9 PM Friday in Chicago is already Saturday in UTC.
        var days = Build([Ep(1, "Show", "2030-01-19T03:00:00Z")]);
        Assert.Equal(new DateOnly(2030, 1, 18), days.Single(d => d.Entries.Count > 0).Date);
    }

    [Fact]
    public void Episodes_of_one_series_on_one_day_are_merged()
    {
        var entry = Build([
            Ep(1, "Show", "2030-01-17T18:00:00Z", hasFile: true),
            Ep(2, "Show", "2030-01-17T18:30:00Z")
        ]).SelectMany(d => d.Entries).Single();
        Assert.Equal((2, 1), (entry.Total, entry.Downloaded));
    }

    [Theory]
    [InlineData("2030-01-17T18:00:00Z", false, false, EntryState.Upcoming)]
    [InlineData("2030-01-16T15:00:00Z", false, false, EntryState.Aired)]
    [InlineData("2030-01-16T15:00:00Z", false, true, EntryState.Downloading)]
    [InlineData("2030-01-16T15:00:00Z", true, false, EntryState.Downloaded)]
    [InlineData("2030-01-17T18:00:00Z", true, false, EntryState.Downloaded)]
    public void State_reflects_file_queue_and_air_time(string airsAt, bool hasFile, bool queued, EntryState expected)
    {
        var days = Build([Ep(7, "Show", airsAt, hasFile)], queued ? [7] : []);
        Assert.Equal(expected, days.SelectMany(d => d.Entries).Single().State);
    }
}
