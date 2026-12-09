package jarrunner.jr.maven;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.logging.Log;

import static java.nio.charset.StandardCharsets.*;

/** The Linux outputs of jr:exe (jr PRP 0025), built on any OS from the jr-linux binaries bundled in this plugin: the binary
 *  with the app's config appended, as jr 1.7.0 reads it from /proc/self/exe: the config, its length as 4 little-endian
 *  bytes, then the 8 bytes JRCTAIL1. An ELF loader ignores bytes after the last segment, so nothing else changes. */
final class LinuxOutputs {
    static final byte[] MAGIC = "JRCTAIL1".getBytes(US_ASCII);
    static final int TRAILER = 12;
    private final Log log;
    private final File dir;
    private final String name;

    LinuxOutputs(Log log, File outputDirectory, String name) {
        this.log = log;
        this.dir = new File(outputDirectory, "linux");
        this.name = name;
    }

    /** x86_64 and/or aarch64 (arm64 is taken as aarch64, the name Linux and jr use). Default both. */
    static List<String> architectures(List<String> asked) throws MojoExecutionException {
        if (asked == null || asked.isEmpty()) return List.of("x86_64", "aarch64");
        var archs = new ArrayList<String>();
        for (var a : asked) {
            var arch = a.equals("arm64") ? "aarch64" : a;
            if (!arch.equals("x86_64") && !arch.equals("aarch64")) throw new MojoExecutionException("linuxArchitectures takes x86_64 and/or aarch64, not " + a);
            if (!archs.contains(arch)) archs.add(arch);
        }
        return archs;
    }

    /** The update file's platform key, the one jr's -Xjr:update looks for on Linux: linux-x86_64 or linux-aarch64. */
    static String platform(String arch) {
        return "linux-" + arch;
    }

    /** The jr-linux binary for the architecture, from this plugin's own resources. */
    static byte[] jr(String arch) throws MojoExecutionException {
        var res = "jr-linux-" + arch;
        try (var in = LinuxOutputs.class.getResourceAsStream(res)) {
            if (in == null) throw new MojoExecutionException("this jr-maven-plugin build carries no " + res + " (it comes from the jr release named in its pom)");
            return in.readAllBytes();
        } catch (IOException e) {
            throw new MojoExecutionException("could not read the bundled " + res, e);
        }
    }

    /** The binary with this config appended; a config already there is replaced. */
    static byte[] stamp(byte[] binary, String config) {
        var plain = Arrays.copyOf(binary, binary.length - trailerSize(binary));
        var text = config.getBytes(UTF_8);
        var out = new ByteArrayOutputStream(plain.length + text.length + TRAILER);
        out.writeBytes(plain);
        out.writeBytes(text);
        out.writeBytes(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(text.length).array());
        out.writeBytes(MAGIC);
        return out.toByteArray();
    }

    /** The config appended to a binary, or null when it carries none: the same checks jr makes. */
    static String read(byte[] binary) {
        var n = trailerSize(binary);
        return n == 0 ? null : new String(binary, binary.length - n, n - TRAILER, UTF_8);
    }

    /** How many bytes the config and its trailer take at the end of the binary; 0 when it does not end with one. */
    private static int trailerSize(byte[] b) {
        if (b.length <= TRAILER || !Arrays.equals(b, b.length - 8, b.length, MAGIC, 0, 8)) return 0;
        var length = ByteBuffer.wrap(b, b.length - TRAILER, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
        return length <= 0 || length > b.length - TRAILER ? 0 : length + TRAILER;
    }

    File binary(String arch, String config) throws Exception {
        dir.mkdirs();
        var out = new File(dir, name + "-" + platform(arch));
        Files.write(out.toPath(), stamp(jr(arch), config));
        MacOutputs.executable(out.toPath());
        log.info("Linux binary (" + arch + "): " + out);
        return out;
    }
}
