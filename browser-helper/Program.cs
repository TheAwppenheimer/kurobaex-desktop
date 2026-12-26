// A small browser window, used only when a website asks the person for a browser check.
// The person completes the check; the window then hands that site's cookies to KurobaEx Desktop.
// Usage: KurobaBrowser.exe <url> <profile folder> <cookie to wait for, or -> <proxy, or ->
using System;
using System.Collections.Generic;
using System.Drawing;
using System.Linq;
using System.Text;
using System.Threading.Tasks;
using System.Web.Script.Serialization;
using System.Windows.Forms;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;

static class Program
{
    [STAThread]
    static int Main(string[] args)
    {
        if (args.Length != 4) return 2;
        Application.EnableVisualStyles();
        var window = new CheckWindow(args[0], args[1], args[2], args[3]);
        Application.Run(window);
        if (window.Error != null) { Write(new { error = window.Error }); return 1; }
        if (window.Result == null) return 3; // closed without finishing
        Write(window.Result);
        return 0;
    }

    static void Write(object value)
    {
        var bytes = Encoding.UTF8.GetBytes(new JavaScriptSerializer().Serialize(value));
        using (var output = Console.OpenStandardOutput()) output.Write(bytes, 0, bytes.Length);
    }
}

class CheckWindow : Form
{
    public object Result;
    public string Error;

    readonly string url, profile, waitFor, proxy;
    readonly WebView2 view = new WebView2 { Dock = DockStyle.Fill };
    readonly Label address = new Label { Dock = DockStyle.Fill, TextAlign = ContentAlignment.MiddleLeft, AutoEllipsis = true };
    bool finishing;

    public CheckWindow(string url, string profile, string waitFor, string proxy)
    {
        this.url = url; this.profile = profile; this.waitFor = waitFor; this.proxy = proxy;
        Text = "Browser check - complete it, then click Done";
        Size = new Size(1000, 760);
        StartPosition = FormStartPosition.CenterScreen;
        var done = new Button { Text = "Done", Dock = DockStyle.Right, Width = 110 };
        done.Click += async (s, e) => await Finish();
        var bar = new Panel { Dock = DockStyle.Top, Height = 36, Padding = new Padding(6) };
        bar.Controls.Add(address);
        bar.Controls.Add(done);
        Controls.Add(view);
        Controls.Add(bar);
        Load += async (s, e) => await Start();
    }

    async Task Start()
    {
        try
        {
            var options = new CoreWebView2EnvironmentOptions();
            if (proxy != "-") options.AdditionalBrowserArguments = "--proxy-server=" + proxy;
            var environment = await CoreWebView2Environment.CreateAsync(null, profile, options);
            await view.EnsureCoreWebView2Async(environment);
            view.CoreWebView2.Settings.AreDevToolsEnabled = false;
            view.CoreWebView2.NewWindowRequested += (s, e) => e.Handled = true;
            view.CoreWebView2.SourceChanged += (s, e) => address.Text = view.CoreWebView2.Source;
            if (waitFor != "-")
            {
                // An old copy of the cookie would close the window before the check is done.
                foreach (var old in await view.CoreWebView2.CookieManager.GetCookiesAsync(url))
                    if (old.Name == waitFor) view.CoreWebView2.CookieManager.DeleteCookie(old);
            }
            view.CoreWebView2.Navigate(url);
            if (waitFor == "-") return;
            var timer = new Timer { Interval = 700 };
            timer.Tick += async (s, e) =>
            {
                if (finishing) return;
                var cookies = await view.CoreWebView2.CookieManager.GetCookiesAsync(url);
                if (cookies.Any(c => c.Name == waitFor)) { timer.Stop(); await Finish(); }
            };
            timer.Start();
        }
        catch (WebView2RuntimeNotFoundException)
        {
            Error = "Microsoft Edge WebView2 is not installed on this PC.";
            Close();
        }
        catch (Exception problem)
        {
            Error = problem.Message;
            Close();
        }
    }

    async Task Finish()
    {
        if (finishing || view.CoreWebView2 == null) return;
        finishing = true;
        var cookies = await view.CoreWebView2.CookieManager.GetCookiesAsync(url);
        Result = new
        {
            userAgent = view.CoreWebView2.Settings.UserAgent,
            cookies = cookies.Select(c => new
            {
                name = c.Name, value = c.Value, domain = c.Domain, path = c.Path, secure = c.IsSecure
            }).ToList()
        };
        Close();
    }
}
