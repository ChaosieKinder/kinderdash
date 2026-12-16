namespace WidgetService.Tests;

public class KomodoSummaryTests
{
    private static KomodoServer Server(string name, string state = "Ok") => new(name, new KomodoServerInfo(state));

    [Fact]
    public void Ignored_containers_count_towards_neither_number()
    {
        var data = KomodoClient.Summarise(
            [new("web", "running", "healthy"), new("backup", "exited", "none")], [Server("a")], ["backup"]);
        Assert.Equal((1, 1), (data.Running, data.Total));
        Assert.Empty(data.Problems);
    }

    [Fact]
    public void Stopped_and_unhealthy_containers_are_named()
    {
        var data = KomodoClient.Summarise(
            [new("web", "running", null), new("sick", "running", "unhealthy"), new("dead", "exited", "none")],
            [Server("a")], []);
        Assert.Equal((1, 3), (data.Running, data.Total));
        Assert.Equal(["dead", "sick"], data.Problems);
    }

    [Fact]
    public void Unreachable_host_is_reported_because_its_containers_are_missing()
    {
        var data = KomodoClient.Summarise(
            [new("web", "running", "healthy")], [Server("a"), Server("b", "NotOk"), Server("c", "Disabled")], []);
        Assert.Equal(["b"], data.HostsDown);
    }
}
