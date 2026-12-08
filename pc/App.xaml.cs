using System.Windows;

namespace TasadduquesBrowser;

public partial class App : Application
{
    protected override void OnStartup(StartupEventArgs e)
    {
        DispatcherUnhandledException += (s, ex) =>
        {
            MessageBox.Show($"Error: {ex.Exception.Message}", "Tasadduque's Browser");
            ex.Handled = true;
        };
        base.OnStartup(e);
    }
}