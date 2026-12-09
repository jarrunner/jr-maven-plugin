package jarrunner.jr.maven;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * The jr binaries the plugin bundles are downloaded by download-maven-plugin. That plugin used to keep a file already in
 * target/jr-bin whatever its content, so moving jr.release left the old binaries in a build without clean. Each download must
 * carry its pinned sha256 and overwrite whatever is there, so only the pinned bytes can end up in the plugin.
 */
class BundledJrPinsTest {
    @Test
    void everyDownloadOverwritesAndIsPinned() throws Exception {
        var pom = Files.readString(Path.of("pom.xml"));
        assertTrue(pom.contains("<overwrite>true</overwrite>"), "download-maven-plugin must overwrite an existing file");
        var wgets = Pattern.compile("<goal>wget</goal>").matcher(pom).results().count();
        var sums = Pattern.compile("<sha256>\\$\\{jr\\.sha256\\.[a-z0-9_-]+\\}</sha256>").matcher(pom).results().count();
        assertEquals(7, wgets);
        assertEquals(wgets, sums, "every download names its sha256");
        for (var k : new String[] {"windows-x86_64", "windows-arm64", "macos", "macos-arm64", "macos-x86_64", "linux-x86_64", "linux-aarch64"}) {
            var tag = "jr.sha256." + k;
            assertTrue(Pattern.compile("<" + Pattern.quote(tag) + ">[0-9a-f]{64}</" + Pattern.quote(tag) + ">").matcher(pom).find(), k);
        }
    }
}
