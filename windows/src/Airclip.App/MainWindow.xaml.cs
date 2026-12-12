using Airclip.Core;
using Microsoft.UI.Windowing;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Windows.ApplicationModel.DataTransfer;
using Windows.Graphics;

namespace Airclip.App;

public sealed partial class MainWindow : Window
{
    private readonly LocalSessionHistory history = new();
    private TrayIcon? tray;
    private bool quitting;
    private bool initialized;

    public MainWindow()
    {
        InitializeComponent();
        initialized = true;
        AppWindow.Resize(new SizeInt32(1000, 720));
        var iconPath = Path.Combine(AppContext.BaseDirectory, "Assets", "Airclip.ico");
        AppWindow.SetIcon(iconPath);
        var hwnd = WinRT.Interop.WindowNative.GetWindowHandle(this);
        tray = new TrayIcon(hwnd, iconPath, ShowWindow, Quit);
        AppWindow.Closing += OnClosing;
        Closed += (_, _) => tray.Dispose();
    }

    private void ShowWindow()
    {
        AppWindow.Show();
        if (AppWindow.Presenter is OverlappedPresenter presenter) presenter.Restore();
        Activate();
    }

    private void OnClosing(AppWindow sender, AppWindowClosingEventArgs args)
    {
        if (quitting || tray?.IsAvailable != true) return;
        args.Cancel = true;
        AppWindow.Hide();
    }

    private void Quit()
    {
        quitting = true;
        tray?.Dispose();
        history.Clear();
        Close();
    }

    private async void CaptureClicked(object sender, RoutedEventArgs e)
    {
        CaptureButton.IsEnabled = false;
        try
        {
            var content = Clipboard.GetContent();
            if (!content.Contains(StandardDataFormats.Text))
            {
                Status.Text = "Copy some text first. Images and files are not supported in this preview.";
                return;
            }
            var text = await content.GetTextAsync();
            var item = history.Add(text);
            if (item is null) { Status.Text = "The clipboard has no text to add."; return; }
            Search.Text = "";
            RefreshItems(item);
            Status.Text = "Added to this PC's local session.";
        }
        catch (System.Runtime.InteropServices.COMException)
        {
            Status.Text = "The clipboard is busy. Try again.";
        }
        finally { CaptureButton.IsEnabled = true; }
    }

    private void CopyClicked(object sender, RoutedEventArgs e)
    {
        if (ClipList.SelectedItem is not LocalTextClip item) return;
        try
        {
            var content = new DataPackage();
            content.SetText(item.Text);
            Clipboard.SetContent(content);
            Clipboard.Flush();
            Status.Text = "Copied.";
        }
        catch (System.Runtime.InteropServices.COMException) { Status.Text = "The clipboard is busy. Try again."; }
    }

    private void DeleteClicked(object sender, RoutedEventArgs e)
    {
        if (ClipList.SelectedItem is LocalTextClip item) history.Remove(item);
        RefreshItems();
        Status.Text = "Removed from this local session.";
    }

    private void ClearClicked(object sender, RoutedEventArgs e)
    {
        history.Clear();
        RefreshItems();
        Status.Text = "Local session cleared. Your system clipboard has not changed.";
    }

    private void RefreshItems(LocalTextClip? selected = null)
    {
        var query = Search.Text;
        var items = history.Items.Where(item => item.Text.Contains(query, StringComparison.OrdinalIgnoreCase)).ToArray();
        ClipList.ItemsSource = items;
        ClipList.SelectedItem = selected is not null && items.Contains(selected) ? selected : items.FirstOrDefault();
        EmptyState.Text = history.Items.Count == 0 ? "Add clipboard text to get started." : "No matching clips.";
        EmptyState.Visibility = items.Length == 0 ? Visibility.Visible : Visibility.Collapsed;
    }

    private void SearchChanged(object sender, TextChangedEventArgs e)
    {
        if (initialized) RefreshItems(ClipList.SelectedItem as LocalTextClip);
    }

    private void ClipSelected(object sender, SelectionChangedEventArgs e)
    {
        if (!initialized) return;
        var item = ClipList.SelectedItem as LocalTextClip;
        SelectedClipPreview.Text = item?.Text ?? "";
        CopyButton.IsEnabled = DeleteButton.IsEnabled = item is not null;
    }

    private void NavigationChanged(NavigationView sender, NavigationViewSelectionChangedEventArgs args)
    {
        if (!initialized) return;
        var page = (args.SelectedItem as NavigationViewItem)?.Tag as string;
        HomePanel.Visibility = page == "home" ? Visibility.Visible : Visibility.Collapsed;
        DevicesPanel.Visibility = page == "devices" ? Visibility.Visible : Visibility.Collapsed;
        SettingsPanel.Visibility = page == "settings" ? Visibility.Visible : Visibility.Collapsed;
    }

    private void ThemeChanged(object sender, SelectionChangedEventArgs e)
    {
        if (!initialized) return;
        Root.RequestedTheme = ThemePicker.SelectedIndex switch
        {
            1 => ElementTheme.Light, 2 => ElementTheme.Dark, _ => ElementTheme.Default
        };
    }

    private void QuitClicked(object sender, RoutedEventArgs e) => Quit();
}
