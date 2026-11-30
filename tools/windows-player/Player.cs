// Build with the Windows .NET Framework compiler. Runtime resources are embedded by the packager.
using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Net;
using System.Reflection;
using System.Security.Cryptography;
using System.Text;
using System.Threading.Tasks;
using System.Web.Script.Serialization;
using System.Windows.Forms;

public class FilePin { public string name, sha256, url; public long size; }
public class RuntimeLock {
    public FilePin jre, graphics;
    public FilePin[] jars, dlls, packages;
    public string jreDirectory, javaHash, armSha256;
}

internal static class Player {
    static readonly string here = AppDomain.CurrentDomain.BaseDirectory;
    static readonly string portable = Path.Combine(here, "PortableData");
    static readonly string root = Directory.Exists(portable) ? portable :
        Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "MonsterLife-Windows");
    static RuntimeLock pins;
    static string log;
    static bool unattended;

    static string At(params string[] parts) { return Path.Combine(root, Path.Combine(parts)); }
    static void Report(string message) {
        Console.WriteLine(message);
        if (log != null) File.AppendAllText(log, DateTime.Now.ToString("s") + " " + message + Environment.NewLine);
    }
    static string Hash(Stream data) {
        using (var sha = SHA256.Create())
            return BitConverter.ToString(sha.ComputeHash(data)).Replace("-", "").ToLowerInvariant();
    }
    static bool Matches(string path, string expected) {
        if (!File.Exists(path)) return false;
        using (var f = File.OpenRead(path)) return Hash(f) == expected;
    }
    static void Install(string path, string expected, Action<string> write) {
        if (Matches(path, expected)) return;
        if (File.Exists(path)) throw new IOException("File has changed. Move it aside before retrying: " + path);
        Directory.CreateDirectory(Path.GetDirectoryName(path));
        string temp = path + "." + Guid.NewGuid().ToString("N") + ".tmp";
        try {
            write(temp);
            if (!Matches(temp, expected)) throw new InvalidDataException("Checksum mismatch: " + Path.GetFileName(path));
            File.Move(temp, path);
        } finally { if (File.Exists(temp)) File.Delete(temp); }
    }
    static Stream Resource(string name) {
        return Assembly.GetExecutingAssembly().GetManifestResourceStream(name);
    }
    static void Extract(ZipArchive zip, string member, string target, string expected) {
        Install(target, expected, temp => {
            var entry = zip.GetEntry(member);
            if (entry == null) throw new InvalidDataException("Missing archive member " + member);
            entry.ExtractToFile(temp);
        });
    }
    static void Fetch(FilePin pin, string dest) {
        Install(dest, pin.sha256, temp => {
            Report("Downloading " + pin.name + " ...");
            using (var client = new WebClient()) {
                client.Headers[HttpRequestHeader.UserAgent] = "MonsterLife-Windows-player";
                client.DownloadFile(pin.url, temp);
            }
        });
    }
    static string PrepareRuntime() {
        var jre = At("runtime", "java", pins.jreDirectory);
        var java = Path.Combine(jre, "bin", "java.exe");
        if (!Matches(java, pins.javaHash)) {
            string archive = At("cache", pins.jre.name);
            Fetch(pins.jre, archive);
            string stage = At("runtime", "java", ".stage-" + Guid.NewGuid().ToString("N"));
            Directory.CreateDirectory(stage);
            try {
                ZipFile.ExtractToDirectory(archive, stage);
                var tree = Path.Combine(stage, pins.jreDirectory);
                if (!Matches(Path.Combine(tree, "bin", "java.exe"), pins.javaHash))
                    throw new InvalidDataException("The extracted Java runtime failed verification.");
                Directory.Move(tree, jre);
            } finally { Directory.Delete(stage, true); }
            File.Delete(archive);
        }
        var angle = At("runtime", "android71", "sdk", "emulator", "lib64", "gles_angle");
        if (pins.dlls.Any(p => !Matches(Path.Combine(angle,p.name),p.sha256))) {
            string archive = At("cache", pins.graphics.name);
            Fetch(pins.graphics, archive);
            using (var z = ZipFile.OpenRead(archive))
                foreach (var p in pins.dlls)
                    Extract(z, "emulator/lib64/gles_angle/" + p.name, Path.Combine(angle,p.name),p.sha256);
            File.Delete(archive);
        }
        foreach (var p in pins.jars) Fetch(p, At("runtime", "lib", p.name));
        return java;
    }
    static void FindAndCopy(string folder, FilePin[] missing, string payload) {
        string game = "com.gameloft.android.ANMP.GloftMKHM";
        var search = new[] {folder, Path.Combine(folder,"Android","obb",game), Path.Combine(folder,game),
            Path.Combine(folder,"original","agmod","payload"), Path.Combine(folder,"obb",game)};
        foreach (var dir in search.Where(Directory.Exists)) {
            foreach (var f in new DirectoryInfo(dir).EnumerateFiles()) {
                if (!(f.Extension.Equals(".apk",StringComparison.OrdinalIgnoreCase) ||
                      f.Extension.Equals(".obb",StringComparison.OrdinalIgnoreCase))) continue;
                var p = missing.FirstOrDefault(i => i.size == f.Length);
                if (p == null || File.Exists(Path.Combine(payload,p.name)) || !Matches(f.FullName,p.sha256)) continue;
                Report("Importing " + p.name);
                Install(Path.Combine(payload,p.name),p.sha256,temp => File.Copy(f.FullName,temp));
            }
        }
    }
    static bool PrepareGame(string input) {
        string payload = At("original","agmod","payload");
        var missing = pins.packages.Where(p => !Matches(Path.Combine(payload,p.name),p.sha256)).ToArray();
        foreach (var p in missing)
            if (File.Exists(Path.Combine(payload,p.name))) throw new IOException("Unexpected cached game file: " + Path.Combine(payload,p.name));
        if (missing.Length > 0) FindAndCopy(input ?? here, missing, payload);
        while ((missing=pins.packages.Where(p => !File.Exists(Path.Combine(payload,p.name))).ToArray()).Length>0) {
            string message = "Select a folder containing your matching Monster Life files. Files still needed:\n\n"
                + string.Join("\n", missing.Select(p=>p.name));
            if (unattended) throw new FileNotFoundException(message);
            if (MessageBox.Show(message,"Monster Life | Import game files",MessageBoxButtons.OKCancel) != DialogResult.OK) return false;
            using (var chooser=new FolderBrowserDialog { Description="Select a game files folder",ShowNewFolderButton=false }) {
                if (chooser.ShowDialog()!=DialogResult.OK) return false;
                FindAndCopy(chooser.SelectedPath,missing,payload);
            }
        }
        using (var z=ZipFile.OpenRead(Path.Combine(payload,pins.packages.Single(p=>p.name.EndsWith(".apk")).name)))
            Extract(z,"lib/armeabi-v7a/libMonsterLife.so",At("original","agmod","analysis","libMonsterLife.installed-original.so"),pins.armSha256);
        return true;
    }
    static string Arg(string value) {
        // Java argument files use slash paths and double quotes, independent of the shell.
        return "\"" + value.Replace('\\','/').Replace("\"","\\\"") + "\"";
    }
    static int Launch(string java, bool smoke, bool windowTest) {
        string host;
        using(var embedded=Resource("host.jar")) {
            string digest=Hash(embedded);
            host=At("runtime","host",digest+".jar");
            Install(host,digest,temp=>{using(var src=Resource("host.jar"))using(var dst=File.Create(temp))src.CopyTo(dst);});
        }
        var run=Path.GetDirectoryName(log);
        string classpath=string.Join(";",new[]{host}.Concat(pins.jars.Select(p=>At("runtime","lib",p.name))));
        string args=Path.Combine(run,"java.args");
        var options = new List<string>{
            "--enable-native-access=ALL-UNNAMED","-Dorg.slf4j.simpleLogger.defaultLogLevel=warn",
            "-Dmonsterlife.libraryProfile=renderer-bounds","-Dmonsterlife.localRanchFriend=true",
            "-Dmonsterlife.localShare=true","-Dmonsterlife.welcomeLetter=true",
            "-Dmonsterlife.interactive="+(smoke?"false":"true"),"-Dmonsterlife.frameBudget=340","-Dmonsterlife.runMillis=120000",
            "-cp",Arg(classpath),"monsterlife.NativeHost",Arg(root),"game",Arg(run)
        };
        if (windowTest) options.Insert(0,"-Dmonsterlife.windowTestFrames=520");
        File.WriteAllLines(args,options,new UTF8Encoding(false));
        Report("Starting Monster Life. Session logs: "+run);
        using(var stdout=new FileStream(Path.Combine(run,"stdout.log"), FileMode.CreateNew, FileAccess.Write, FileShare.ReadWrite))
        using(var stderr=new FileStream(Path.Combine(run,"stderr.log"), FileMode.CreateNew, FileAccess.Write, FileShare.ReadWrite))
        using(var child=Process.Start(new ProcessStartInfo(java,"@\""+args+"\""){
            WorkingDirectory=root,UseShellExecute=false,CreateNoWindow=true,RedirectStandardOutput=true,RedirectStandardError=true
        })) {
            var output=child.StandardOutput.BaseStream.CopyToAsync(stdout);
            var errors=child.StandardError.BaseStream.CopyToAsync(stderr);
            child.WaitForExit(); Task.WaitAll(output,errors); return child.ExitCode;
        }
    }
    [STAThread] public static int Main(string[] args) {
        try {
            string input=null; bool prepare=false, smoke=false, windowTest=false;
            for(int i=0;i<args.Length;i++) {
                if(args[i]=="--import" && i+1<args.Length) input=Path.GetFullPath(args[++i]);
                else if(args[i]=="--prepare") prepare=true;
                else if(args[i]=="--smoke") smoke=true;
                else if(args[i]=="--window-test") windowTest=true;
                else throw new ArgumentException("Unknown or incomplete argument: "+args[i]);
            }
            unattended=prepare||smoke||windowTest;
            ServicePointManager.SecurityProtocol=SecurityProtocolType.Tls12;
            Directory.CreateDirectory(root);
            string run=At("logs","native-host",DateTime.Now.ToString("yyyyMMdd-HHmmss-fff")+"-"+Process.GetCurrentProcess().Id);
            Directory.CreateDirectory(run); log=Path.Combine(run,"launcher.log");
            using (var guard=new FileStream(At("player.lock"),FileMode.OpenOrCreate,FileAccess.ReadWrite,FileShare.None)) {
                File.WriteAllText(At("logs","native-host","latest-run.txt"),run);
                using(var r=new StreamReader(Resource("runtime-lock.json")))
                    pins=new JavaScriptSerializer().Deserialize<RuntimeLock>(r.ReadToEnd());
                Report("Monster Life for Windows | Data: "+root);
                if(!PrepareGame(input))return 0;
                string java=PrepareRuntime();
                if(prepare){Report("Ready to play offline.");return 0;}
                int code=Launch(java,smoke,windowTest);
                if(code!=0)throw new Exception("Game stopped with exit code "+code+". See "+run);
            }
            return 0;
        } catch(Exception ex) {
            Console.Error.WriteLine(ex);
            if(log!=null)File.AppendAllText(log,ex.ToString());
            if(!unattended)MessageBox.Show(ex.Message+"\n\n"+log,"Monster Life",MessageBoxButtons.OK,MessageBoxIcon.Error);
            return 1;
        }
    }
}
