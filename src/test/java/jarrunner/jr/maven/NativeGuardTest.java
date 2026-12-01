package jarrunner.jr.maven;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipFile;
import org.apache.maven.plugin.MojoExecutionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The native-library guard (PRP 001W). Synthetic libraries run everywhere; the real GraalVM-built test libraries are used
 *  when a folder with them is given (system property jr.test.nativeDir: testapp.dll built with jr entry points, testapp-plain.dll without them). */
class NativeGuardTest {

    @TempDir Path dir;

    /** A minimal PE32+ dll whose export table names exactly {@code exports}. */
    static byte[] pe(int machine, List<String> exports) {
        var b = ByteBuffer.allocate(0x600).order(ByteOrder.LITTLE_ENDIAN);
        b.put(0, (byte) 'M').put(1, (byte) 'Z').putInt(0x3C, 0x80);
        b.putInt(0x80, 0x00004550).putShort(0x84, (short) machine).putShort(0x86, (short) 1).putShort(0x94, (short) 240).putShort(0x96, (short) 0x2022);
        b.putShort(0x98, (short) 0x20B);
        b.putInt(0x98 + 112, 0x1000).putInt(0x98 + 116, 0x200); // export directory RVA and size
        var sec = 0x98 + 240;
        b.put(sec, (byte) '.').put(sec + 1, (byte) 'e').putInt(sec + 8, 0x400).putInt(sec + 12, 0x1000).putInt(sec + 16, 0x400).putInt(sec + 20, 0x200);
        var base = 0x200; // file offset of RVA 0x1000
        b.putInt(base + 24, exports.size()).putInt(base + 32, 0x1000 + 0x100);
        var strings = 0x1000 + 0x180;
        for (var i = 0; i < exports.size(); i++) {
            b.putInt(base + 0x100 + 4 * i, strings);
            var name = exports.get(i).getBytes(StandardCharsets.US_ASCII);
            b.put(base + (strings - 0x1000), name);
            strings += name.length + 1;
        }
        return b.array();
    }

    static byte[] elf(int machine, String... names) throws Exception {
        var out = new ByteArrayOutputStream();
        var h = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN);
        h.put(new byte[] {0x7F, 'E', 'L', 'F'}).putShort(16, (short) 3).putShort(18, (short) machine);
        out.write(h.array());
        for (var n : names) out.write(("\0" + n + "\0").getBytes(StandardCharsets.US_ASCII));
        return out.toByteArray();
    }

    static byte[] macho(int cpu, int fileType, String... names) throws Exception {
        var out = new ByteArrayOutputStream();
        var h = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN);
        h.putInt(0, 0xFEEDFACF).putInt(4, cpu).putInt(12, fileType);
        out.write(h.array());
        for (var n : names) out.write(("\0_" + n + "\0").getBytes(StandardCharsets.US_ASCII));
        return out.toByteArray();
    }

    Path file(String name, byte[] bytes) throws Exception {
        var p = dir.resolve(name);
        Files.write(p, bytes);
        return p;
    }

    String fails(String platform, Path f) {
        return assertThrows(MojoExecutionException.class, () -> NativeGuard.check(platform, f)).getMessage();
    }

    @Test void windowsLibraryWithTheEntryPointsPasses() throws Exception {
        NativeGuard.check("windows-x86_64", file("a.dll", pe(0x8664, List.of("graal_create_isolate", "jr_main", "jr_set_exit_callback"))));
        NativeGuard.check("windows-aarch64", file("b.dll", pe(0xAA64, List.of("graal_create_isolate", "jr_main"))));
    }

    @Test void windowsLibraryWithoutJrMainFailsAndSaysWhatJarrunnerDoesNotDo() throws Exception {
        var msg = fails("windows-x86_64", file("plain.dll", pe(0x8664, List.of("graal_create_isolate", "graal_tear_down_isolate"))));
        assertTrue(msg.contains("does not export jr_main"), msg);
        assertTrue(msg.contains("do not compile native images"), msg);
        assertTrue(msg.contains("native-image --shared"), msg);
        assertTrue(msg.contains(NativeGuard.DOC), msg);
    }

    @Test void windowsLibraryOfTheWrongArchitectureFails() throws Exception {
        var msg = fails("windows-aarch64", file("c.dll", pe(0x8664, List.of("graal_create_isolate", "jr_main"))));
        assertTrue(msg.contains("x86_64 dll, not windows-aarch64"), msg);
    }

    @Test void aTextFileRenamedDllFails() throws Exception {
        var msg = fails("windows-x86_64", file("fake.dll", "this is not a library".getBytes(StandardCharsets.UTF_8)));
        assertTrue(msg.contains("not usable") && msg.contains("no MZ header"), msg);
    }

    @Test void aMissingFileFailsAndNamesThePlatform() {
        var msg = fails("macos-arm64", dir.resolve("nothing.dylib"));
        assertTrue(msg.contains("macos-arm64") && msg.contains("its file does not exist"), msg);
        assertTrue(msg.contains("do not compile native images"), msg);
    }

    @Test void anUnknownPlatformFails() throws Exception {
        assertTrue(fails("beos-x86", file("x.dll", new byte[8])).contains("is not one of"));
    }

    @Test void linuxAndMacLibraries() throws Exception {
        NativeGuard.check("linux-x86_64", file("a.so", elf(0x3E, "graal_create_isolate", "jr_main")));
        NativeGuard.check("macos-arm64", file("a.dylib", macho(0x0100000C, 6, "graal_create_isolate", "jr_main")));
        assertTrue(fails("linux-x86_64", file("b.so", elf(0x3E, "graal_create_isolate"))).contains("does not name jr_main"));
        assertTrue(fails("linux-aarch64", file("c.so", elf(0x3E, "graal_create_isolate", "jr_main"))).contains("another CPU"));
        assertTrue(fails("macos-arm64", file("d.dylib", macho(0x01000007, 6, "graal_create_isolate", "jr_main"))).contains("another CPU"));
        assertTrue(fails("macos-arm64", file("e.dylib", macho(0x0100000C, 2, "graal_create_isolate", "jr_main"))).contains("not a dynamic library"));
        assertTrue(fails("macos-arm64", file("f.dylib", "text".getBytes(StandardCharsets.UTF_8))).contains("not a Mach-O"));
    }

    // ---- the real libraries GraalVM built for the 001W test app, when present ----

    static Path realDir() {
        return Path.of(System.getProperty("jr.test.nativeDir", "no-such-folder"));
    }

    @Test void aRealGraalVmLibraryWithTheEntryPointsPasses() {
        var real = realDir().resolve("testapp.dll");
        assumeTrue(Files.isRegularFile(real), "no real native-image library here");
        assertDoesNotThrow(() -> NativeGuard.check("windows-x86_64", real));
    }

    @Test void aRealGraalVmLibraryWithoutTheEntryPointsFails() {
        var real = realDir().resolve("testapp-plain.dll");
        assumeTrue(Files.isRegularFile(real), "no real native-image library here");
        var msg = fails("windows-x86_64", real);
        assertTrue(msg.contains("does not export jr_main"), msg);
    }

    @Test void theMojoBakesTheNativeSectionAndTheReleaseCarriesTheZip() throws Exception {
        var real = realDir().resolve("testapp.dll");
        assumeTrue(Files.isRegularFile(real) && System.getProperty("os.name", "").startsWith("Windows"), "needs Windows and a real native-image library");
        var m = new ExeMojo();
        m.jar = TestApp.jar(dir);
        m.name = "hello";
        m.appId = "io.github.example:hello";
        m.appVersion = "1.0";
        m.source = "url";
        m.jarUrl = "https://example.org/dl/hello-{sha8}.jar";
        var keep = System.getProperty("jr.test.keepDir"); // set it to look at what the build wrote
        m.outputDirectory = keep != null ? new File(keep, "out") : dir.resolve("out3").toFile();
        m.releaseDirectory = keep != null ? new File(keep, "rel") : dir.resolve("rel").toFile();
        m.aot = false;
        m.nativeLibraries = List.of(new NativeLibrary("windows-x86_64", real.toFile(), null));
        m.execute();
        var json = Files.readString(m.outputDirectory.toPath().resolve("hello.jrc.json"));
        assertTrue(json.contains("\"native\"") && json.contains("\"platforms\"") && json.contains("\"windows-x86_64\""), json);
        assertTrue(json.contains("\"crc32\"") && json.contains("\"file\" : \"hello-windows-x86_64.dll\""), json);
        assertTrue(json.contains("https://example.org/dl/hello-windows-x86_64-"), json);
        try (var files = Files.list(m.releaseDirectory.toPath())) {
            assertTrue(files.anyMatch(f -> f.getFileName().toString().matches("hello-windows-x86_64-[0-9a-f]{8}\\.dll\\.zip")), "the zip is in the release folder");
        }
        assertTrue(Files.readString(m.releaseDirectory.toPath().resolve("SHA256SUMS")).contains(".dll.zip"), "the zip is in SHA256SUMS");
    }

    @Test void bakeWritesAFlatZipAndTheNativeSection() throws Exception {
        var lib = file("lib.dll", pe(0x8664, List.of("graal_create_isolate", "jr_main")));
        var out = dir.resolve("o").toFile();
        var bake = new NativeBake(List.of(new NativeLibrary("windows-x86_64", lib.toFile(), null)), "myapp", out, null, "https://example.org/dl/", "crc32");
        assertEquals(1, bake.zips.size());
        var zip = bake.zips.get(0);
        assertTrue(zip.getName().matches("myapp-windows-x86_64-[0-9a-f]{8}\\.dll\\.zip"), zip.getName());
        try (var z = new ZipFile(zip)) {
            assertEquals(1, z.size());
            assertEquals("myapp-windows-x86_64.dll", z.entries().nextElement().getName());
        }
        @SuppressWarnings("unchecked")
        var e = (java.util.Map<String, Object>) ((java.util.Map<String, Object>) bake.node.get("platforms")).get("windows-x86_64");
        assertEquals("myapp-windows-x86_64.dll", e.get("file"));
        assertEquals(true, e.get("zip"));
        assertEquals(64, ((String) e.get("sha256")).length());
        assertEquals(8, ((String) e.get("crc32")).length());
        assertTrue(e.get("sources").toString().contains("https://example.org/dl/" + zip.getName()), e.get("sources").toString());
        var again = new NativeBake(List.of(new NativeLibrary("windows-x86_64", lib.toFile(), null)), "myapp", dir.resolve("o2").toFile(), null, "https://example.org/dl/", null);
        assertEquals(zip.getName(), again.zips.get(0).getName(), "the same library gives the same zip");
        assertEquals("crc32", bake.node.get("verify"));
    }

    @Test void zipLevelIsConfigurableAndReproducible() throws Exception {
        var lib = file("lib3.dll", pe(0x8664, List.of("graal_create_isolate", "jr_main")));
        var l = List.of(new NativeLibrary("windows-x86_64", lib.toFile(), null));
        var stored = new NativeBake(l, "myapp", dir.resolve("z0").toFile(), null, "https://example.org/dl/", null, 0);
        var stored2 = new NativeBake(l, "myapp", dir.resolve("z0b").toFile(), null, "https://example.org/dl/", null, 0);
        var best = new NativeBake(l, "myapp", dir.resolve("z9").toFile(), null, "https://example.org/dl/", null, 9);
        var dflt = new NativeBake(l, "myapp", dir.resolve("zd").toFile(), null, "https://example.org/dl/", null);
        assertEquals(stored.zips.get(0).getName(), stored2.zips.get(0).getName(), "same level, same zip");
        assertEquals(best.zips.get(0).getName(), dflt.zips.get(0).getName(), "the default is level 9");
        assertTrue(stored.zips.get(0).length() > best.zips.get(0).length() || !stored.zips.get(0).getName().equals(best.zips.get(0).getName()));
        assertThrows(MojoExecutionException.class, () -> new NativeBake(l, "myapp", dir.resolve("z10").toFile(), null, "https://example.org/dl/", null, 10));
        assertThrows(MojoExecutionException.class, () -> new NativeBake(l, "myapp", dir.resolve("zm").toFile(), null, "https://example.org/dl/", null, -1));
    }

    @Test void bakeNeedsAnAddress() throws Exception {
        var lib = file("lib2.dll", pe(0x8664, List.of("graal_create_isolate", "jr_main")));
        var ex = assertThrows(MojoExecutionException.class, () -> new NativeBake(List.of(new NativeLibrary("windows-x86_64", lib.toFile(), null)), "myapp", dir.resolve("o3").toFile(), null, null, null));
        assertTrue(ex.getMessage().contains("download address"), ex.getMessage());
    }

    @Test void aDeclaredButMissingLibraryStopsTheMojo() throws Exception {
        var m = new ExeMojo();
        m.jar = TestApp.jar(dir);
        m.name = "hello";
        m.appId = "io.github.example:hello";
        m.appVersion = "1.0";
        m.source = "path";
        m.outputDirectory = dir.resolve("out2").toFile();
        m.aot = false;
        m.nativeLibraries = List.of(new NativeLibrary("macos-arm64", new File(dir.toFile(), "not-brought-here.dylib"), null));
        var ex = assertThrows(MojoExecutionException.class, m::execute);
        assertTrue(ex.getMessage().contains("macos-arm64") && ex.getMessage().contains("does not exist"), ex.getMessage());
    }
}
