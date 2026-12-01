package jarrunner.jr.maven;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.apache.maven.plugin.MojoExecutionException;

/** PRP 001W: what is baked for the native libraries handed to the plugin. For each platform: the guard (NativeGuard), then
 *  a flat zip of the library named {@code <name>-<platform>-<sha8>.<ext>.zip} (the entry inside is {@code <name>-<platform>.<ext>},
 *  so the zip's own hash does not depend on its name; the config carries it as native.platforms.<p>.file), the zip's
 *  SHA-256 (what jr checks after the download), the library's CRC32 (jr's per-launch check) and SHA-256, and the url.
 *  The zip is written the same way every time (fixed entry time, deflate at the chosen level, default maximum), so a rebuild of the same library has the same hash. */
final class NativeBake {
    final Map<String, Object> node = new LinkedHashMap<>();
    final List<File> zips = new ArrayList<>();

    /** @param urlPattern may hold {sha8}, {platform}, {name}, {ext}; its default is the release's base url plus the zip's file name */
    NativeBake(List<NativeLibrary> libs, String name, File outDir, String urlPattern, String baseUrl, String verify) throws Exception {
        this(libs, name, outDir, urlPattern, baseUrl, verify, Deflater.BEST_COMPRESSION);
    }

    /** @param zipLevel java.util.zip.Deflater level 0 to 9 of the zip (9 is the default: a native library is downloaded once per version) */
    NativeBake(List<NativeLibrary> libs, String name, File outDir, String urlPattern, String baseUrl, String verify, int zipLevel) throws Exception {
        if (zipLevel < 0 || zipLevel > 9) throw new MojoExecutionException("nativeZipLevel must be 0 to 9 (java.util.zip.Deflater levels), not " + zipLevel);
        var platforms = new LinkedHashMap<String, Object>();
        for (var lib : libs) {
            NativeGuard.check(lib.platform, lib.file == null ? null : lib.file.toPath());
            if (platforms.containsKey(lib.platform)) throw new MojoExecutionException("nativeLibraries names " + lib.platform + " twice");
            var ext = NativeGuard.extension(lib.platform);
            var inside = name + "-" + lib.platform + "." + ext;
            outDir.mkdirs();
            var tmp = new File(outDir, inside + ".zip.tmp");
            var libDigest = digests(lib.file);
            zip(lib.file, inside, tmp, zipLevel);
            var zipSha = digests(tmp).sha;
            var sha8 = zipSha.substring(0, 8);
            var zipName = name + "-" + lib.platform + "-" + sha8 + "." + ext + ".zip";
            var zip = new File(outDir, zipName);
            Files.move(tmp.toPath(), zip.toPath(), StandardCopyOption.REPLACE_EXISTING);
            zips.add(zip);
            var pattern = lib.url != null ? lib.url : urlPattern;
            String url;
            if (pattern != null) {
                url = pattern.replace("{sha8}", sha8).replace("{platform}", lib.platform).replace("{name}", name).replace("{ext}", ext);
            } else if (baseUrl != null) {
                url = baseUrl + zipName;
            } else {
                throw new MojoExecutionException("The native library for " + lib.platform + " needs a download address: set nativeUrl (or its <url>), "
                        + "or releaseBaseUrl / jarUrl so the zip is published beside the release.");
            }
            var e = new LinkedHashMap<String, Object>();
            e.put("sha256", zipSha);
            e.put("crc32", libDigest.crc);
            e.put("dllSha256", libDigest.sha);
            e.put("file", inside);
            e.put("zip", true);
            e.put("sources", List.of(Map.of("url", url)));
            platforms.put(lib.platform, e);
        }
        if (verify != null) node.put("verify", verify);
        node.put("platforms", platforms);
    }

    private record Digest(String sha, String crc) {}

    private static Digest digests(File f) throws Exception {
        var md = MessageDigest.getInstance("SHA-256");
        var crc = new CRC32();
        try (var in = Files.newInputStream(f.toPath())) {
            var buf = new byte[1 << 16];
            for (int n; (n = in.read(buf)) > 0; ) {
                md.update(buf, 0, n);
                crc.update(buf, 0, n);
            }
        }
        return new Digest(HexFormat.of().formatHex(md.digest()), String.format("%08x", crc.getValue()));
    }


    private static void zip(File lib, String entryName, File out, int level) throws IOException {
        try (var z = new ZipOutputStream(Files.newOutputStream(out.toPath()))) {
            z.setLevel(level);
            var e = new ZipEntry(entryName);
            e.setTime(315532800000L); // 1980-01-01: the same bytes for the same library
            z.putNextEntry(e);
            Files.copy(lib.toPath(), z);
            z.closeEntry();
        }
    }
}
