package jarrunner.jr.maven;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import org.apache.maven.plugin.MojoExecutionException;

/** PRP 001W: the guard that stops anyone from believing that naming a platform makes jarrunner compile a GraalVM native
 *  image. For every platform handed to the plugin, the library must exist and must be a shared library with jr's entry
 *  points, {@code jr_main} and {@code graal_create_isolate} ({@code jr_set_exit_callback} is optional).
 *
 *  How far the check goes, honestly: on Windows it reads the PE export table (machine type and exported names). On macOS
 *  and Linux it checks the magic, the file type (dylib, shared object) and the CPU, and that the two entry names are in
 *  the file as whole symbol strings; it does not parse the Mach-O or ELF symbol tables, so a file that merely mentions
 *  the names would pass. It proves "this is a shared library of the right platform that names jr's entry points", not that
 *  the entry points work; the end-to-end run is the proof of that. */
final class NativeGuard {
    private NativeGuard() {}

    static final String DOC = "https://github.com/jarrunner/jr-maven-plugin#native-images";
    static final List<String> PLATFORMS = List.of("windows-x86_64", "windows-aarch64", "macos-arm64", "macos-x86_64", "linux-x86_64", "linux-aarch64");

    static String extension(String platform) {
        return platform.startsWith("windows") ? "dll" : platform.startsWith("macos") ? "dylib" : "so";
    }

    /** Throws with a message a user can act on; returns normally when the library passes. */
    static void check(String platform, Path file) throws MojoExecutionException {
        if (platform == null || !PLATFORMS.contains(platform)) {
            throw new MojoExecutionException("nativeLibrary platform '" + platform + "' is not one of " + PLATFORMS + ". " + tail());
        }
        if (file == null || !Files.isRegularFile(file)) {
            throw new MojoExecutionException("The native library for " + platform + " is declared but its file does not exist: " + file
                    + ". A build step that should have produced it (GraalVM native-image --shared, run for " + platform + ") did not, or its output was not brought here. " + tail());
        }
        String why;
        try {
            why = platform.startsWith("windows") ? pe(platform, file) : platform.startsWith("macos") ? macho(platform, file) : elf(platform, file);
        } catch (IOException | RuntimeException e) {
            why = "it could not be read (" + e + ")";
        }
        if (why != null) {
            throw new MojoExecutionException("The file declared as the native library for " + platform + " is not usable: " + file + " " + why + ". " + tail());
        }
    }

    private static String tail() {
        return "jr and jr-maven-plugin do not compile native images. A native library must be built with GraalVM native-image --shared, "
                + "for that platform, on a build that includes jr's entry points (jr_main and graal_create_isolate; jr_set_exit_callback is optional), "
                + "and that built file is what nativeLibraries takes. Setting a platform does not build anything. See " + DOC;
    }

    // ---- Windows: the PE export table ----

    private static String pe(String platform, Path file) throws IOException {
        try (var ch = FileChannel.open(file, StandardOpenOption.READ)) {
            var map = ch.map(FileChannel.MapMode.READ_ONLY, 0, ch.size()).order(ByteOrder.LITTLE_ENDIAN);
            if (map.limit() < 0x40 || map.get(0) != 'M' || map.get(1) != 'Z') return "is not a Windows dll (no MZ header)";
            var pe = map.getInt(0x3C);
            if (pe < 0 || pe + 24 > map.limit() || map.getInt(pe) != 0x00004550) return "is not a Windows dll (no PE header)";
            var machine = map.getShort(pe + 4) & 0xFFFF;
            var want = platform.equals("windows-aarch64") ? 0xAA64 : 0x8664;
            if (machine != want) return "is a " + (machine == 0x8664 ? "x86_64" : machine == 0xAA64 ? "aarch64" : "0x" + Integer.toHexString(machine)) + " dll, not " + platform;
            var sections = map.getShort(pe + 6) & 0xFFFF;
            var optSize = map.getShort(pe + 20) & 0xFFFF;
            var opt = pe + 24;
            var magic = map.getShort(opt) & 0xFFFF;
            var dirs = opt + (magic == 0x20B ? 112 : 96);
            if (magic != 0x20B && magic != 0x10B) return "has an unknown PE optional header";
            if ((map.getShort(pe + 22) & 0x2000) == 0) return "is a Windows program, not a dll";
            var exportRva = map.getInt(dirs);
            var exportSize = map.getInt(dirs + 4);
            if (exportRva == 0 || exportSize == 0) return "exports nothing (a native-image library is built with --shared and exports graal_create_isolate and jr_main)";
            var table = opt + optSize;
            var dir = fileOffset(map, table, sections, exportRva);
            if (dir < 0 || dir + 40 > map.limit()) return "has a damaged export table";
            var count = map.getInt(dir + 24);
            var names = fileOffset(map, table, sections, map.getInt(dir + 32));
            var found = new ArrayList<String>();
            for (var i = 0; names >= 0 && i < count && i < 100_000; i++) {
                var at = fileOffset(map, table, sections, map.getInt(names + 4 * i));
                if (at < 0) continue;
                var end = at;
                while (end < map.limit() && map.get(end) != 0) end++;
                var bytes = new byte[end - at];
                map.get(at, bytes);
                found.add(new String(bytes, StandardCharsets.US_ASCII));
            }
            return missing(found);
        }
    }

    private static int fileOffset(ByteBuffer map, int table, int sections, int rva) {
        for (var i = 0; i < sections; i++) {
            var s = table + 40 * i;
            var va = map.getInt(s + 12);
            var size = Math.max(map.getInt(s + 8), map.getInt(s + 16));
            if (Integer.compareUnsigned(rva, va) >= 0 && Integer.compareUnsigned(rva, va + size) < 0) return map.getInt(s + 20) + (rva - va);
        }
        return -1;
    }

    private static String missing(List<String> exported) {
        var lack = new ArrayList<String>();
        for (var need : List.of("jr_main", "graal_create_isolate")) if (!exported.contains(need)) lack.add(need);
        return lack.isEmpty() ? null : "does not export " + String.join(" and ", lack) + " (exports " + exported.size() + " names)";
    }

    // ---- macOS and Linux: magic, type, CPU and the entry names as whole strings ----

    private static String macho(String platform, Path file) throws IOException {
        var head = ByteBuffer.wrap(read(file, 16));
        var magic = head.order(ByteOrder.BIG_ENDIAN).getInt(0);
        if (magic == 0xCAFEBABE) {
            // a universal file: the slices are not unpacked here, only the names are looked for
        } else if (magic == 0xCFFAEDFE) {
            head.order(ByteOrder.LITTLE_ENDIAN);
            var cpu = head.getInt(4);
            var want = platform.equals("macos-arm64") ? 0x0100000C : 0x01000007;
            if (cpu != want) return "is built for another CPU than " + platform;
            if (head.getInt(12) != 6) return "is a Mach-O file but not a dynamic library (dylib)";
        } else {
            return "is not a Mach-O library";
        }
        return names(file, "_");
    }

    private static String elf(String platform, Path file) throws IOException {
        var head = ByteBuffer.wrap(read(file, 20)).order(ByteOrder.LITTLE_ENDIAN);
        if (head.get(0) != 0x7F || head.get(1) != 'E' || head.get(2) != 'L' || head.get(3) != 'F') return "is not an ELF library";
        if (head.getShort(16) != 3) return "is an ELF file but not a shared object";
        var want = platform.equals("linux-aarch64") ? 0xB7 : 0x3E;
        if ((head.getShort(18) & 0xFFFF) != want) return "is built for another CPU than " + platform;
        return names(file, "");
    }

    /** Both entry names must be in the file as whole strings (NUL on both sides; Mach-O prefixes a symbol with '_'). */
    private static String names(Path file, String prefix) throws IOException {
        var lack = new ArrayList<String>();
        for (var need : List.of("jr_main", "graal_create_isolate")) {
            if (!contains(file, ("\0" + prefix + need + "\0").getBytes(StandardCharsets.US_ASCII))) lack.add(need);
        }
        return lack.isEmpty() ? null : "does not name " + String.join(" and ", lack) + " among its symbols";
    }

    private static byte[] read(Path file, int n) throws IOException {
        try (var in = Files.newInputStream(file)) {
            return in.readNBytes(n);
        }
    }

    private static boolean contains(Path file, byte[] needle) throws IOException {
        try (var in = Files.newInputStream(file)) {
            var buf = new byte[1 << 20];
            var keep = needle.length - 1;
            var have = 0;
            for (int n; (n = in.read(buf, have, buf.length - have)) > 0; ) {
                var total = have + n;
                for (var i = 0; i + needle.length <= total; i++) {
                    var j = 0;
                    while (j < needle.length && buf[i + j] == needle[j]) j++;
                    if (j == needle.length) return true;
                }
                have = Math.min(keep, total);
                System.arraycopy(buf, total - have, buf, 0, have);
            }
        }
        return false;
    }
}
