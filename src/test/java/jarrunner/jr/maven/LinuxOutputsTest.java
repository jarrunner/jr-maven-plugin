package jarrunner.jr.maven;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import org.apache.maven.plugin.MojoExecutionException;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** jr PRP 0025: the Linux outputs. Needs the bundled jr-linux binaries (downloaded from the jr release, see the pom). */
class LinuxOutputsTest {

    @TempDir Path dir;

    ExeMojo mojo(File jar) {
        var m = new ExeMojo();
        m.jar = jar;
        m.name = "hello";
        m.appId = "io.github.example:hello";
        m.appVersion = "1.2.3";
        m.source = "path";
        m.outputDirectory = dir.resolve("out").toFile();
        m.aot = false;
        m.platforms = List.of("linux");
        return m;
    }

    @ParameterizedTest
    @ValueSource(strings = {"x86_64", "aarch64"})
    void theConfigIsAppendedAndReadsBack(String arch) throws Exception {
        var jr = LinuxOutputs.jr(arch);
        assertArrayEquals(new byte[] {0x7f, 'E', 'L', 'F'}, Arrays.copyOf(jr, 4));
        assertNull(LinuxOutputs.read(jr), "the release binary carries no config");
        var config = "{\"app\":{\"name\":\"hello\"},\"text\":\"é日本🙂\"}";
        var out = LinuxOutputs.stamp(jr, config);
        assertEquals(config, LinuxOutputs.read(out));
        var bytes = config.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        assertEquals(jr.length + bytes + 12, out.length);
        assertArrayEquals(jr, Arrays.copyOf(out, jr.length), "the binary itself is unchanged");
        assertEquals(bytes, ByteBuffer.wrap(out, out.length - 12, 4).order(ByteOrder.LITTLE_ENDIAN).getInt());
        assertEquals("JRCTAIL1", new String(out, out.length - 8, 8, java.nio.charset.StandardCharsets.US_ASCII));
    }

    @Test void restampingReplacesTheOldConfig() throws Exception {
        var jr = LinuxOutputs.jr("x86_64");
        var twice = LinuxOutputs.stamp(LinuxOutputs.stamp(jr, "x".repeat(5000)), "{}");
        assertEquals("{}", LinuxOutputs.read(twice));
        assertEquals(jr.length + 2 + 12, twice.length);
    }

    @Test void aBrokenTrailerIsNoConfig() throws Exception {
        var jr = LinuxOutputs.jr("x86_64");
        var tooLong = ByteBuffer.allocate(jr.length + 16).order(ByteOrder.LITTLE_ENDIAN).put(jr).put("junk".getBytes()).putInt(Integer.MAX_VALUE).put(LinuxOutputs.MAGIC).array();
        assertNull(LinuxOutputs.read(tooLong));
    }

    @Test void architecturesDefaultToBothAndTakeArm64AsAarch64() throws Exception {
        assertEquals(List.of("x86_64", "aarch64"), LinuxOutputs.architectures(null));
        assertEquals(List.of("aarch64"), LinuxOutputs.architectures(List.of("arm64", "aarch64")));
        var e = assertThrows(MojoExecutionException.class, () -> LinuxOutputs.architectures(List.of("riscv64")));
        assertTrue(e.getMessage().contains("riscv64"), e.getMessage());
    }

    /** A release lists each Linux binary under exe with the key jr's -Xjr:update looks for, and SHA256SUMS lists them. */
    @Test void releaseListsBothBinariesInTheUpdateFile() throws Exception {
        var m = mojo(TestApp.jar(dir));
        m.source = "url";
        m.jarUrl = "https://github.com/example/hello/releases/download/v1.2.3/hello.jar";
        m.releaseDirectory = dir.resolve("out/release").toFile();
        m.execute();
        var rel = m.releaseDirectory.toPath();
        var exe = ExeMojo.mapper().readTree(rel.resolve("hello.update.json").toFile()).path("releases").get(0).path("exe");
        var sums = Files.readString(rel.resolve("SHA256SUMS"));
        for (var arch : List.of("x86_64", "aarch64")) {
            var file = "hello-linux-" + arch;
            var entry = exe.path("linux-" + arch);
            assertEquals(ReleaseWriter.sha256(rel.resolve(file).toFile()), entry.path("sha256").asText());
            assertEquals("https://github.com/example/hello/releases/download/v1.2.3/" + file, entry.path("urls").get(0).asText());
            assertTrue(sums.contains("  " + file + "\n"), sums);
            var cfg = ExeMojo.mapper().readTree(LinuxOutputs.read(Files.readAllBytes(rel.resolve(file))));
            assertEquals(m.jarUrl, cfg.path("jar").path("sources").get(0).path("url").asText());
        }
        assertFalse(exe.has("windows-x86_64"), "a Linux-only build publishes no exe");
    }

    /** source=path built on another OS: the build machine's path means nothing on Linux, so the jar is beside the binary. */
    @Test void sourcePathOffLinuxExpectsTheJarBesideTheBinary() throws Exception {
        var m = mojo(TestApp.jar(dir));
        m.linuxArchitectures = List.of("x86_64");
        m.execute();
        var bin = dir.resolve("out/linux/hello-linux-x86_64");
        assertFalse(Files.exists(dir.resolve("out/linux/hello-linux-aarch64")));
        var path = ExeMojo.mapper().readTree(LinuxOutputs.read(Files.readAllBytes(bin))).path("jar").path("sources").get(0).path("path").asText();
        var onLinux = System.getProperty("os.name", "").startsWith("Linux");
        assertEquals(onLinux ? m.jar.getAbsolutePath() : "hello.jar", path);
    }

    /** On Linux, the built binary runs its jar. */
    @Test void theBinaryRunsOnLinux() throws Exception {
        var onLinux = System.getProperty("os.name", "").startsWith("Linux");
        var arch = System.getProperty("os.arch", "").equals("aarch64") ? "aarch64" : "x86_64";
        Assumptions.assumeTrue(onLinux, "runs only on Linux");
        var m = mojo(TestApp.jar(dir));
        m.linuxArchitectures = List.of(arch);
        m.javaHome = System.getProperty("java.home");
        m.execute();
        var out = TestApp.run(List.of(dir.resolve("out/linux/hello-linux-" + arch).toString(), "a", "b"));
        assertTrue(out.startsWith("0\n") && out.contains("hello a,b version=1.2.3"), out);
    }
}
