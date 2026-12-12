using Microsoft.UI.Xaml;

namespace Airclip.App;

public partial class App : Application
{
    private MainWindow? window;
    public App() => InitializeComponent();

    protected override void OnLaunched(LaunchActivatedEventArgs args)
    {
        try
        {
            window = new MainWindow();
            window.Activate();
        }
        catch (Exception error)
        {
            // Opt-in startup diagnostics for CI; no clipboard content is accessed here.
            var diagnosticsPath = Environment.GetEnvironmentVariable("AIRCLIP_STARTUP_DIAGNOSTICS");
            if (!string.IsNullOrEmpty(diagnosticsPath)) File.WriteAllText(diagnosticsPath, error.ToString());
            throw;
        }
    }
}
