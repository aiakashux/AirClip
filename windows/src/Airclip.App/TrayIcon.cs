using System.Runtime.InteropServices;

namespace Airclip.App;

/// <summary>Win32 notification icon; all methods run on the window's UI thread.</summary>
internal sealed class TrayIcon : IDisposable
{
    private const uint CallbackMessage = 0x8001;
    private const nuint SubclassId = 1;
    private readonly nint hwnd;
    private readonly Action open;
    private readonly Action quit;
    private readonly SubclassProc callback; // Keep the unmanaged callback rooted.
    private readonly uint taskbarCreated;
    private NotifyIconData data;
    private bool subclassInstalled;
    private bool disposed;
    public bool IsAvailable { get; private set; }

    public TrayIcon(nint hwnd, string iconPath, Action open, Action quit)
    {
        this.hwnd = hwnd;
        this.open = open;
        this.quit = quit;
        callback = WindowProc;
        taskbarCreated = RegisterWindowMessage("TaskbarCreated");
        data = new NotifyIconData
        {
            Size = (uint)Marshal.SizeOf<NotifyIconData>(), Window = hwnd, Id = 1,
            Flags = 1 | 2 | 4, CallbackMessage = CallbackMessage,
            Icon = LoadImage(0, iconPath, 1, 32, 32, 0x10), Tip = "Airclip — local preview",
            Info = "", InfoTitle = ""
        };
        if (data.Icon == 0) return;
        subclassInstalled = SetWindowSubclass(hwnd, callback, SubclassId, 0);
        if (subclassInstalled) IsAvailable = ShellNotifyIcon(0, ref data);
    }

    private nint WindowProc(nint window, uint message, nuint wParam, nint lParam, nuint id, nuint reference)
    {
        if (!disposed)
        {
            if (taskbarCreated != 0 && message == taskbarCreated)
                IsAvailable = ShellNotifyIcon(0, ref data);
            if (message == CallbackMessage)
            {
                switch ((uint)lParam)
                {
                    case 0x0202: // WM_LBUTTONUP
                        open();
                        break;
                    case 0x0205: // WM_RBUTTONUP
                        ShowMenu();
                        break;
                }
                return 0;
            }
        }
        return DefSubclassProc(window, message, wParam, lParam);
    }

    private void ShowMenu()
    {
        var menu = CreatePopupMenu();
        if (menu == 0) return;
        uint command;
        try
        {
            AppendMenu(menu, 0, 1, "Open Airclip");
            AppendMenu(menu, 0, 2, "Quit Airclip");
            if (!GetCursorPos(out var position)) return;
            SetForegroundWindow(hwnd);
            command = TrackPopupMenu(menu, 0x0100 | 0x0002, position.X, position.Y, 0, hwnd, 0);
            PostMessage(hwnd, 0, 0, 0); // Allow dismissal on the next outside click.
        }
        finally { DestroyMenu(menu); }
        if (command == 1) open();
        if (command == 2) quit();
    }

    public void Dispose()
    {
        if (disposed) return;
        disposed = true;
        if (IsAvailable) ShellNotifyIcon(2, ref data);
        IsAvailable = false;
        if (subclassInstalled) RemoveWindowSubclass(hwnd, callback, SubclassId);
        if (data.Icon != 0) DestroyIcon(data.Icon);
    }

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    private struct NotifyIconData
    {
        public uint Size;
        public nint Window;
        public uint Id, Flags, CallbackMessage;
        public nint Icon;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 128)] public string Tip;
        public uint State, StateMask;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 256)] public string Info;
        public uint TimeoutOrVersion;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 64)] public string InfoTitle;
        public uint InfoFlags;
        public Guid Guid;
        public nint BalloonIcon;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct Point { public int X, Y; }

    [UnmanagedFunctionPointer(CallingConvention.Winapi)]
    private delegate nint SubclassProc(nint hwnd, uint message, nuint wParam, nint lParam, nuint id, nuint reference);

    [DllImport("shell32.dll", EntryPoint = "Shell_NotifyIconW", CharSet = CharSet.Unicode)]
    [return: MarshalAs(UnmanagedType.Bool)] private static extern bool ShellNotifyIcon(uint message, ref NotifyIconData data);
    [DllImport("comctl32.dll")]
    [return: MarshalAs(UnmanagedType.Bool)] private static extern bool SetWindowSubclass(nint hwnd, SubclassProc callback, nuint id, nuint reference);
    [DllImport("comctl32.dll")]
    [return: MarshalAs(UnmanagedType.Bool)] private static extern bool RemoveWindowSubclass(nint hwnd, SubclassProc callback, nuint id);
    [DllImport("comctl32.dll")] private static extern nint DefSubclassProc(nint hwnd, uint message, nuint wParam, nint lParam);
    [DllImport("user32.dll", EntryPoint = "RegisterWindowMessageW", CharSet = CharSet.Unicode)] private static extern uint RegisterWindowMessage(string name);
    [DllImport("user32.dll", EntryPoint = "LoadImageW", CharSet = CharSet.Unicode)] private static extern nint LoadImage(nint instance, string name, uint type, int width, int height, uint flags);
    [DllImport("user32.dll")][return: MarshalAs(UnmanagedType.Bool)] private static extern bool DestroyIcon(nint icon);
    [DllImport("user32.dll")] private static extern nint CreatePopupMenu();
    [DllImport("user32.dll", EntryPoint = "AppendMenuW", CharSet = CharSet.Unicode)]
    [return: MarshalAs(UnmanagedType.Bool)] private static extern bool AppendMenu(nint menu, uint flags, nuint id, string text);
    [DllImport("user32.dll")] private static extern uint TrackPopupMenu(nint menu, uint flags, int x, int y, int reserved, nint hwnd, nint rectangle);
    [DllImport("user32.dll")][return: MarshalAs(UnmanagedType.Bool)] private static extern bool DestroyMenu(nint menu);
    [DllImport("user32.dll")][return: MarshalAs(UnmanagedType.Bool)] private static extern bool GetCursorPos(out Point point);
    [DllImport("user32.dll")][return: MarshalAs(UnmanagedType.Bool)] private static extern bool SetForegroundWindow(nint hwnd);
    [DllImport("user32.dll", EntryPoint = "PostMessageW")][return: MarshalAs(UnmanagedType.Bool)] private static extern bool PostMessage(nint hwnd, uint message, nuint wParam, nint lParam);
}
