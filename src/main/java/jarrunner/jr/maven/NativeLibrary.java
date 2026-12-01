package jarrunner.jr.maven;

import java.io.File;

/** One native-image library the build already produced, for one platform (PRP 001W). The only way to turn native on for a
 *  platform is to hand the plugin that platform's library: there is no on/off switch, and nothing here builds a library.
 *  <pre>
 *  &lt;nativeLibraries&gt;
 *    &lt;nativeLibrary&gt;
 *      &lt;platform&gt;windows-x86_64&lt;/platform&gt;
 *      &lt;file&gt;${project.build.directory}/native/myapp.dll&lt;/file&gt;
 *    &lt;/nativeLibrary&gt;
 *  &lt;/nativeLibraries&gt; </pre> */
public class NativeLibrary {
    /** windows-x86_64, windows-aarch64, macos-arm64, macos-x86_64, linux-x86_64 or linux-aarch64 (the update file's names). */
    String platform;
    /** The library GraalVM native-image --shared produced for that platform (.dll, .dylib or .so). */
    File file;
    /** Optional: where this platform's zip is downloaded from; {sha8} is replaced. Default: nativeUrl's pattern. */
    String url;

    public NativeLibrary() {}

    NativeLibrary(String platform, File file, String url) {
        this.platform = platform;
        this.file = file;
        this.url = url;
    }
}
