using Microsoft.UI.Xaml;

namespace Airclip.App;

public partial class App : Application
{
    private MainWindow? window;
    public App() => InitializeComponent();

    protected override void OnLaunched(LaunchActivatedEventArgs args)
    {
        var diagnosticsPath = Environment.GetEnvironmentVariable("AIRCLIP_STARTUP_DIAGNOSTICS");
        EventHandler<System.Runtime.ExceptionServices.FirstChanceExceptionEventArgs> startupError = (_, e) =>
        {
            if (!string.IsNullOrEmpty(diagnosticsPath)) File.AppendAllText(diagnosticsPath, e.Exception + Environment.NewLine);
        };
        if (!string.IsNullOrEmpty(diagnosticsPath)) AppDomain.CurrentDomain.FirstChanceException += startupError;
        try
        {
            window = new MainWindow();
            window.Activate();
        }
        catch (Exception error)
        {
            // Opt-in startup diagnostics for CI; no clipboard content is accessed here.
            if (!string.IsNullOrEmpty(diagnosticsPath)) File.AppendAllText(diagnosticsPath, error.ToString());
            throw;
        }
        finally { AppDomain.CurrentDomain.FirstChanceException -= startupError; }
    }
}
