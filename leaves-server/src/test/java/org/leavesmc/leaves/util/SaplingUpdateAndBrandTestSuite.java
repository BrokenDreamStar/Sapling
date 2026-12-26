package org.leavesmc.leaves.util;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.papermc.paper.ServerBuildInfo;
import io.papermc.paper.ServerBuildInfoImpl;
import net.kyori.adventure.key.Key;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class SaplingUpdateAndBrandTestSuite {

    @Test
    void brandCompatibilityAcceptsPaperLeavesAndSapling() {
        ServerBuildInfo info = new ServerBuildInfoImpl(
            Key.key("leavesmc", "leaves"),
            "Sapling",
            "26.3",
            "26.3",
            OptionalInt.empty(),
            Instant.EPOCH,
            Optional.of("ver/26.3"),
            Optional.of("bfd70bb")
        );

        assertEquals("Sapling", info.brandName());
        assertTrue(info.isBrandCompatible(ServerBuildInfo.BRAND_PAPER_ID));
        assertTrue(info.isBrandCompatible(Key.key("leavesmc", "leaves")));
        assertTrue(info.isBrandCompatible(Key.key("sapling", "sapling")));
        assertFalse(info.isBrandCompatible(Key.key("papermc", "folia")));
    }

    @Test
    void matchesMinecraftVersionEnforcesStrictBoundaries() {
        assertTrue(LeavesUpdateHelper.matchesMinecraftVersion("26.3-12-bfd70bb", "26.3"));
        assertTrue(LeavesUpdateHelper.matchesMinecraftVersion("v26.3-12-bfd70bb", "26.3"));
        assertTrue(LeavesUpdateHelper.matchesMinecraftVersion("Sapling-26.3-12-bfd70bb", "26.3"));
        assertTrue(LeavesUpdateHelper.matchesMinecraftVersion("sapling-26.3-1", "26.3"));
        assertTrue(LeavesUpdateHelper.matchesMinecraftVersion("sapling-26.4.1", "26.4.1"));

        assertFalse(LeavesUpdateHelper.matchesMinecraftVersion("26.4.1-1-fd5a244", "26.4"));
        assertFalse(LeavesUpdateHelper.matchesMinecraftVersion("26.1.2-5-d6e689d", "26.1"));
        assertFalse(LeavesUpdateHelper.matchesMinecraftVersion("26.4-1-fd5a244", "26.3"));
    }

    @Test
    void selectReleaseFiltersMcVersionPreReleaseAndExtractsSha256() {
        String sha263Stable = "a".repeat(64);
        String sha263Pre = "b".repeat(64);
        String json = """
            [
              {
                "tag_name": "26.4.1-3-fd5a244",
                "name": "Sapling-26.4.1-3-fd5a244",
                "draft": false,
                "prerelease": false,
                "assets": [
                  {
                    "name": "sapling-26.4.1.jar",
                    "browser_download_url": "https://github.com/BrokenDreamStar/Sapling/releases/download/26.4.1-3-fd5a244/sapling-26.4.1.jar",
                    "digest": "sha256:%s"
                  }
                ]
              },
              {
                "tag_name": "26.3-5-9999999",
                "name": "Sapling-26.3-5-9999999",
                "draft": false,
                "prerelease": true,
                "assets": [
                  {
                    "name": "sapling-26.3-sources.jar",
                    "browser_download_url": "https://example.com/sources.jar"
                  },
                  {
                    "name": "sapling-26.3.jar",
                    "browser_download_url": "https://github.com/BrokenDreamStar/Sapling/releases/download/26.3-5-9999999/sapling-26.3.jar",
                    "digest": "sha256:%s"
                  }
                ]
              },
              {
                "tag_name": "26.3-4-bfd70bb",
                "name": "Sapling-26.3-4-bfd70bb",
                "draft": false,
                "prerelease": false,
                "body": "### Checksum\\n| File | sapling-26.3.jar |\\n| --- | --- |\\n| SHA256 | %s |",
                "assets": [
                  {
                    "name": "sapling-26.3.jar",
                    "browser_download_url": "https://github.com/BrokenDreamStar/Sapling/releases/download/26.3-4-bfd70bb/sapling-26.3.jar"
                  }
                ]
              }
            ]
            """.formatted("c".repeat(64), sha263Pre, sha263Stable);

        JsonArray releases = JsonParser.parseString(json).getAsJsonArray();

        // With allowExperimental=false, skips 26.4.1 and skips 26.3 pre-release, picks 26.3-4-bfd70bb
        LeavesUpdateHelper.ReleaseLookupResult stableLookup =
            LeavesUpdateHelper.selectReleaseFromJson(releases, "26.3", false, "bfd70bb");
        assertNotNull(stableLookup.release());
        assertEquals("26.3-4-bfd70bb", stableLookup.release().tagName());
        assertEquals("26.3-5-9999999", stableLookup.skippedPreReleaseTag());
        assertEquals(sha263Stable, stableLookup.release().sha256());
        assertFalse(stableLookup.release().needUpdate());

        // Older commit sees needUpdate=true
        LeavesUpdateHelper.ReleaseLookupResult olderCommitLookup =
            LeavesUpdateHelper.selectReleaseFromJson(releases, "26.3", false, "1111111");
        assertNotNull(olderCommitLookup.release());
        assertTrue(olderCommitLookup.release().needUpdate());

        // With allowExperimental=true, picks 26.3-5-9999999 pre-release and parses native GitHub digest
        LeavesUpdateHelper.ReleaseLookupResult expLookup =
            LeavesUpdateHelper.selectReleaseFromJson(releases, "26.3", true, "bfd70bb");
        assertNotNull(expLookup.release());
        assertEquals("26.3-5-9999999", expLookup.release().tagName());
        assertEquals(sha263Pre, expLookup.release().sha256());
        assertTrue(expLookup.release().preRelease());
        assertTrue(expLookup.release().needUpdate());
    }

    @Test
    void resolveDownloadUrlSupportsDirectLegacyAndMirrorPrefixes() {
        String raw = "https://github.com/BrokenDreamStar/Sapling/releases/download/26.3-1-bfd70bb/sapling-26.3.jar";
        assertEquals(raw, LeavesUpdateHelper.resolveDownloadUrl(raw, "github"));
        assertEquals(raw, LeavesUpdateHelper.resolveDownloadUrl(raw, "application"));
        assertEquals(raw, LeavesUpdateHelper.resolveDownloadUrl(raw, "cloud"));
        assertEquals("https://ghfast.top/" + raw, LeavesUpdateHelper.resolveDownloadUrl(raw, "https://ghfast.top/"));
        assertEquals("https://ghfast.top/" + raw, LeavesUpdateHelper.resolveDownloadUrl(raw, "https://ghfast.top"));
    }

    @Test
    void inspectLeavesclipBundleAndSha256Validation(@TempDir Path tempDir) throws Exception {
        Path validBundle = tempDir.resolve("sapling-valid.jar");
        try (OutputStream out = Files.newOutputStream(validBundle);
             ZipOutputStream zip = new ZipOutputStream(out)) {
            writeEntry(zip, "META-INF/versions.list", "hash\tid\tpath\n");
            writeEntry(zip, "META-INF/libraries.list", "hash\tid\tpath\n");
            writeEntry(zip, "META-INF/leavesclip-version", "3.0.10\n");
        }

        assertEquals(
            LeavesUpdateHelper.BundleCompatibility.COMPATIBLE,
            LeavesUpdateHelper.inspectLeavesclipBundle(validBundle, "3.0.10")
        );
        assertEquals(
            LeavesUpdateHelper.BundleCompatibility.LAUNCHER_VERSION_CHANGED,
            LeavesUpdateHelper.inspectLeavesclipBundle(validBundle, "3.1.0")
        );

        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] bytes = Files.readAllBytes(validBundle);
        StringBuilder hex = new StringBuilder();
        for (byte b : digest.digest(bytes)) {
            hex.append(String.format("%02x", b));
        }
        assertTrue(LeavesUpdateHelper.isFileValidSha256(validBundle, hex.toString()));
        assertFalse(LeavesUpdateHelper.isFileValidSha256(validBundle, "0".repeat(64)));

        Path invalidJar = tempDir.resolve("plain.jar");
        try (OutputStream out = Files.newOutputStream(invalidJar);
             ZipOutputStream zip = new ZipOutputStream(out)) {
            writeEntry(zip, "META-INF/MANIFEST.MF", "Manifest-Version: 1.0\n");
        }
        assertEquals(
            LeavesUpdateHelper.BundleCompatibility.INVALID_BUNDLE,
            LeavesUpdateHelper.inspectLeavesclipBundle(invalidJar, "3.0.10")
        );
    }

    @Test
    void versionFetcherBranchesAndCompareParsing() {
        assertEquals(
            List.of("ver/26.4.1", "ver/26.4", "main"),
            LeavesVersionFetcher.candidateBranches("26.4.1", "HEAD")
        );
        assertEquals(
            List.of("feat/test", "ver/26.3", "main"),
            LeavesVersionFetcher.candidateBranches("26.3", "feat/test")
        );

        JsonObject identical = JsonParser.parseString("{\"status\":\"identical\",\"behind_by\":0}").getAsJsonObject();
        assertEquals(0, LeavesVersionFetcher.parseCompareDistance(identical));

        JsonObject behind = JsonParser.parseString("{\"status\":\"behind\",\"behind_by\":7}").getAsJsonObject();
        assertEquals(7, LeavesVersionFetcher.parseCompareDistance(behind));

        JsonObject ahead = JsonParser.parseString("{\"status\":\"ahead\",\"ahead_by\":2,\"behind_by\":0}").getAsJsonObject();
        assertEquals(LeavesVersionFetcher.DISTANCE_AHEAD, LeavesVersionFetcher.parseCompareDistance(ahead));

        JsonObject divergedBehind = JsonParser.parseString("{\"status\":\"diverged\",\"ahead_by\":1,\"behind_by\":4}").getAsJsonObject();
        assertEquals(4, LeavesVersionFetcher.parseCompareDistance(divergedBehind));
    }

    private static void writeEntry(ZipOutputStream zip, String name, String content) throws Exception {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }
}
