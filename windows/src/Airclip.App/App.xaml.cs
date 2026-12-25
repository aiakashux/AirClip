using Microsoft.UI.Xaml;

namespace Airclip.App;

public partial class App : Application
{
    private MainWindow? window;
    public App()
    {
        InitializeComponent();
        var diagnosticsPath = Environment.GetEnvironmentVariable("AIRCLIP_STARTUP_DIAGNOSTICS");
        if (!string.IsNullOrEmpty(diagnosticsPath))
        {
            DebugSettings.IsXamlResourceReferenceTracingEnabled = true;
            DebugSettings.XamlResourceReferenceFailed += (_, args) =>
                File.AppendAllText(diagnosticsPath, "XAML resource: " + args.Message + Environment.NewLine);
        }
    }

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
            if (!string.IsNullOrEmpty(diagnosticsPath))
            {
                var details = string.Join(Environment.NewLine, error.GetType().GetProperties().Select(property =>
                    $"{property.Name}={property.GetValue(error)}"));
                File.AppendAllText(diagnosticsPath, $"HRESULT=0x{error.HResult:X8}{Environment.NewLine}{error}{Environment.NewLine}{details}");
            }
            throw;
        }
        finally { AppDomain.CurrentDomain.FirstChanceException -= startupError; }
    }
}
