package org.leavesmc.leaves.util;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonSyntaxException;
import io.papermc.paper.ServerBuildInfo;
import net.minecraft.util.Util;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.LeavesLogger;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.channels.ReadableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.LocalTime;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.TRUNCATE_EXISTING;
import static java.nio.file.StandardOpenOption.WRITE;

public class LeavesUpdateHelper {

    public static final String GITHUB_REPO = LeavesVersionFetcher.GITHUB_REPO;
    private static final String RELEASES_API_URL = "https://api.github.com/repos/" + GITHUB_REPO + "/releases?per_page=30";

    private static final String AUTO_UPDATE_DIR = "auto_update";
    private static final String SAPLING_SUBDIR = "sapling";
    private static final String CORE_PATH_FILE_NAME = AUTO_UPDATE_DIR + File.separator + "core.path";

    private static final int API_CONNECT_TIMEOUT_MS = 10_000;
    private static final int API_READ_TIMEOUT_MS = 15_000;
    private static final int DOWNLOAD_CONNECT_TIMEOUT_MS = 15_000;
    private static final int DOWNLOAD_READ_TIMEOUT_MS = 60_000;
    private static final int MAX_REDIRECTS = 5;

    private static final Pattern HEX_64_PATTERN = Pattern.compile("(?i)^[0-9a-f]{64}$");
    private static final Pattern HEX_COMMIT_PATTERN = Pattern.compile("(?i)^[0-9a-f]{7,40}$");
    private static final Pattern TABLE_SHA256_PATTERN = Pattern.compile("(?im)\\|\\s*SHA-?256\\s*\\|\\s*`?([0-9a-f]{64})`?\\s*\\|");

    private static final Gson GSON = new Gson();
    private static final ReentrantLock UPDATE_LOCK = new ReentrantLock();
    private static volatile boolean updateTaskStarted = false;
    private static volatile boolean schedulerInitialized = false;

    private static final ScheduledExecutorService AUTO_UPDATE_EXECUTOR = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "Sapling-AutoUpdate-Scheduler");
        thread.setDaemon(true);
        return thread;
    });

    public static void init() {
        if (!LeavesConfig.mics.autoUpdate.enable) {
            return;
        }
        synchronized (LeavesUpdateHelper.class) {
            if (schedulerInitialized) {
                return;
            }
            schedulerInitialized = true;
        }

        LocalTime currentTime = LocalTime.now();
        long dailyTaskPeriod = TimeUnit.DAYS.toMillis(1);

        for (String time : LeavesConfig.mics.autoUpdate.updateTime) {
            try {
                String[] parts = time.trim().split(":");
                LocalTime taskTime = LocalTime.of(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]));
                Duration initialDelay = Duration.between(currentTime, taskTime);
                if (initialDelay.isNegative()) {
                    initialDelay = initialDelay.plusDays(1);
                }
                AUTO_UPDATE_EXECUTOR.scheduleAtFixedRate(
                    LeavesUpdateHelper::tryUpdateLeaves,
                    initialDelay.toMillis(),
                    dailyTaskPeriod,
                    TimeUnit.MILLISECONDS
                );
            } catch (Exception ignored) {
                LeavesLogger.LOGGER.warn("Illegal auto-update time ignored: {}", time);
            }
        }
    }

    public static void tryUpdateSapling() {
        tryUpdateLeaves();
    }

    public static void tryUpdateLeaves() {
        UPDATE_LOCK.lock();
        try {
            if (!updateTaskStarted) {
                updateTaskStarted = true;
                Thread worker = new Thread(LeavesUpdateHelper::downloadSaplingUpdate, "Sapling-AutoUpdate-Worker");
                worker.setDaemon(true);
                worker.start();
            } else {
                LeavesLogger.LOGGER.info("A Sapling update check is already in progress.");
            }
        } finally {
            UPDATE_LOCK.unlock();
        }
    }

    private static void downloadSaplingUpdate() {
        try {
            ServerBuildInfo version = ServerBuildInfo.buildInfo();
            if (version.gitCommit().isEmpty()) {
                LeavesLogger.LOGGER.warn("Current build has no git commit metadata; cannot safely check for updates.");
                return;
            }

            String currentCommit = version.gitCommit().get();
            String mcVersion = version.minecraftVersionId();
            boolean allowExperimental = Boolean.TRUE.equals(LeavesConfig.mics.autoUpdate.allowExperimental);
            String userAgent = LeavesVersionFetcher.buildUserAgent(version);

            LeavesLogger.LOGGER.info("Current Sapling version: MC {} (commit {}). Checking GitHub Releases...", mcVersion, currentCommit);
            ReleaseLookupResult lookup = lookupLatestRelease(mcVersion, allowExperimental, currentCommit, userAgent);

            if (lookup.errorMessage() != null) {
                LeavesLogger.LOGGER.warn("Update check stopped: {}", lookup.errorMessage());
                return;
            }

            SaplingReleaseInfo release = lookup.release();
            if (release == null) {
                if (lookup.skippedPreReleaseTag() != null) {
                    LeavesLogger.LOGGER.info(
                        "Found pre-release {}, but experimental updates are disabled. Set misc.auto-update.allow-experimental to true in leaves.yml to update.",
                        lookup.skippedPreReleaseTag()
                    );
                } else {
                    LeavesLogger.LOGGER.info("No published Sapling release found on GitHub for Minecraft {}.", mcVersion);
                }
                return;
            }

            if (!release.needUpdate()) {
                LeavesLogger.LOGGER.info("You are already running the latest Sapling release ({}).", release.tagName());
                return;
            }

            // Prevent downgrading when running a local/branch commit newer than the latest published release tag
            int distanceToRelease = LeavesVersionFetcher.fetchCommitDistanceFromGitHub(
                GITHUB_REPO,
                release.tagName(),
                currentCommit,
                userAgent
            );
            if (distanceToRelease == 0 || distanceToRelease == LeavesVersionFetcher.DISTANCE_AHEAD) {
                LeavesLogger.LOGGER.info(
                    "Current build ({}) is already up to date with or ahead of release {}; skipping update.",
                    currentCommit,
                    release.tagName()
                );
                return;
            }

            if (release.sha256() == null) {
                LeavesLogger.LOGGER.warn(
                    "Release {} asset {} does not expose a SHA-256 digest; refusing unverified auto-update.",
                    release.tagName(),
                    release.assetName()
                );
                return;
            }

            String downloadUrl = resolveDownloadUrl(release.downloadUrl(), LeavesConfig.mics.autoUpdate.source);
            Path saplingDir = Path.of(AUTO_UPDATE_DIR, SAPLING_SUBDIR);
            Files.createDirectories(saplingDir);

            String localFileName = buildLocalJarFileName(release.tagName(), release.assetName());
            Path cacheFile = saplingDir.resolve(localFileName + ".cache");
            Files.deleteIfExists(cacheFile);

            LeavesLogger.LOGGER.info("Downloading Sapling release {} ({}) ...", release.tagName(), release.assetName());
            try {
                downloadToFile(downloadUrl, userAgent, cacheFile);
            } catch (IOException e) {
                LeavesLogger.LOGGER.warn("Failed to download Sapling update from {}", downloadUrl, e);
                Files.deleteIfExists(cacheFile);
                return;
            }

            if (!isFileValidSha256(cacheFile, release.sha256())) {
                LeavesLogger.LOGGER.warn(
                    "SHA-256 verification failed for downloaded file {} (expected {}). Discarding file.",
                    release.assetName(),
                    release.sha256()
                );
                Files.deleteIfExists(cacheFile);
                return;
            }

            BundleCompatibility compatibility = inspectLeavesclipBundle(cacheFile, readCurrentLauncherLeavesclipVersion());
            if (compatibility == BundleCompatibility.INVALID_BUNDLE) {
                LeavesLogger.LOGGER.warn("Downloaded jar {} is not a valid Sapling/Leavesclip bundler jar; aborting update.", release.assetName());
                Files.deleteIfExists(cacheFile);
                return;
            }

            Path targetCore = saplingDir.resolve(localFileName);
            Path backupCore = saplingDir.resolve(localFileName + ".old");
            Util.safeReplaceFile(targetCore, cacheFile, backupCore);

            String relativeCorePath = AUTO_UPDATE_DIR + File.separator + SAPLING_SUBDIR + File.separator + localFileName;
            if (compatibility == BundleCompatibility.LAUNCHER_VERSION_CHANGED
                && !Boolean.getBoolean("leavesclip.skip-leavesclip-version-check")) {
                LeavesLogger.LOGGER.warn(
                    "Downloaded verified Sapling {} to {}, but the outer Leavesclip launcher version changed. Please replace your startup jar with {} manually.",
                    release.tagName(),
                    relativeCorePath,
                    relativeCorePath
                );
                return;
            }

            Files.writeString(Path.of(CORE_PATH_FILE_NAME), relativeCorePath, StandardCharsets.UTF_8, CREATE, WRITE, TRUNCATE_EXISTING);
            LeavesLogger.LOGGER.info("Sapling update {} downloaded and verified ({}). Please restart your server to apply.", release.tagName(), relativeCorePath);
        } catch (Exception e) {
            LeavesLogger.LOGGER.error("Sapling update failed", e);
        } finally {
            updateTaskStarted = false;
        }
    }

    private static void downloadToFile(
        @NotNull String urlString,
        @NotNull String userAgent,
        @NotNull Path destination
    ) throws IOException {
        String currentUrl = urlString;
        for (int redirect = 0; redirect <= MAX_REDIRECTS; redirect++) {
            HttpURLConnection connection = (HttpURLConnection) URI.create(currentUrl).toURL().openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(DOWNLOAD_CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(DOWNLOAD_READ_TIMEOUT_MS);
            connection.setRequestProperty("User-Agent", userAgent);
            connection.connect();

            int code = connection.getResponseCode();
            if (code == HttpURLConnection.HTTP_MOVED_PERM
                || code == HttpURLConnection.HTTP_MOVED_TEMP
                || code == HttpURLConnection.HTTP_SEE_OTHER
                || code == 307
                || code == 308) {
                String location = connection.getHeaderField("Location");
                connection.disconnect();
                if (location == null || location.isBlank()) {
                    throw new IOException("Redirect response without Location header from " + currentUrl);
                }
                currentUrl = URI.create(currentUrl).resolve(location).toString();
                continue;
            }

            if (code < 200 || code >= 300) {
                connection.disconnect();
                throw new IOException("HTTP " + code + " while downloading " + currentUrl);
            }

            try (
                InputStream in = connection.getInputStream();
                ReadableByteChannel source = Channels.newChannel(in);
                FileChannel out = FileChannel.open(destination, CREATE, WRITE, TRUNCATE_EXISTING)
            ) {
                long position = 0;
                long transferred;
                while ((transferred = out.transferFrom(source, position, 1024 * 1024)) > 0) {
                    position += transferred;
                }
            } finally {
                connection.disconnect();
            }
            return;
        }
        throw new IOException("Too many redirects while downloading " + urlString);
    }

    static @Nullable SaplingReleaseInfo fetchLatestReleaseInfo(
        @NotNull String mcVersion,
        boolean allowExperimental,
        @Nullable String currentCommit
    ) {
        String userAgent = LeavesVersionFetcher.buildUserAgent(ServerBuildInfo.buildInfo());
        return lookupLatestRelease(mcVersion, allowExperimental, currentCommit, userAgent).release();
    }

    private static @NotNull ReleaseLookupResult lookupLatestRelease(
        @NotNull String mcVersion,
        boolean allowExperimental,
        @Nullable String currentCommit,
        @NotNull String userAgent
    ) {
        try {
            HttpURLConnection connection = (HttpURLConnection) URI.create(RELEASES_API_URL).toURL().openConnection();
            connection.setConnectTimeout(API_CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(API_READ_TIMEOUT_MS);
            connection.setRequestProperty("User-Agent", userAgent);
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            connection.connect();

            int code = connection.getResponseCode();
            if (code == HttpURLConnection.HTTP_NOT_FOUND) {
                return new ReleaseLookupResult(null, null, "GitHub repository " + GITHUB_REPO + " has no accessible releases");
            }
            if (code < 200 || code >= 300) {
                return new ReleaseLookupResult(null, null, "GitHub Releases API returned HTTP " + code);
            }

            try (BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))) {
                JsonArray releases = GSON.fromJson(reader, JsonArray.class);
                if (releases == null) {
                    return new ReleaseLookupResult(null, null, "Empty response from GitHub Releases API");
                }
                return selectReleaseFromJson(releases, mcVersion, allowExperimental, currentCommit);
            } catch (JsonSyntaxException e) {
                return new ReleaseLookupResult(null, null, "Malformed JSON from GitHub Releases API: " + e.getMessage());
            }
        } catch (IOException | IllegalArgumentException e) {
            return new ReleaseLookupResult(null, null, "Failed to reach GitHub Releases API: " + e.getMessage());
        }
    }

    static @NotNull ReleaseLookupResult selectReleaseFromJson(
        @NotNull JsonArray releases,
        @NotNull String mcVersion,
        boolean allowExperimental,
        @Nullable String currentCommit
    ) {
        String skippedPreReleaseTag = null;

        for (JsonElement element : releases) {
            if (!element.isJsonObject()) {
                continue;
            }
            JsonObject rel = element.getAsJsonObject();
            if (getBoolean(rel, "draft")) {
                continue;
            }
            String tagName = getString(rel, "tag_name");
            if (tagName == null || tagName.isBlank()) {
                continue;
            }
            String releaseName = getString(rel, "name");
            JsonArray assets = rel.has("assets") && rel.get("assets").isJsonArray()
                ? rel.getAsJsonArray("assets")
                : new JsonArray();

            JsonObject jarAsset = findRunnableJarAsset(assets, mcVersion);
            if (jarAsset == null) {
                continue;
            }
            String assetName = getString(jarAsset, "name");
            String downloadUrl = getString(jarAsset, "browser_download_url");
            if (assetName == null || downloadUrl == null) {
                continue;
            }

            boolean versionMatched = matchesMinecraftVersion(tagName, mcVersion)
                || (releaseName != null && matchesMinecraftVersion(releaseName, mcVersion))
                || (!looksLikeVersionedIdentifier(tagName) && matchesMinecraftVersion(stripJarSuffix(assetName), mcVersion));
            if (!versionMatched) {
                continue;
            }

            boolean preRelease = getBoolean(rel, "prerelease");
            if (preRelease && !allowExperimental) {
                if (skippedPreReleaseTag == null) {
                    skippedPreReleaseTag = tagName;
                }
                continue;
            }

            String sha256 = extractSha256(getString(jarAsset, "digest"), getString(rel, "body"), assetName);
            String releaseCommit = extractCommitFromRelease(tagName, getString(rel, "target_commitish"));
            boolean needUpdate = !isSameCommit(currentCommit, releaseCommit);

            return new ReleaseLookupResult(
                new SaplingReleaseInfo(tagName, assetName, downloadUrl, sha256, preRelease, needUpdate),
                skippedPreReleaseTag,
                null
            );
        }

        return new ReleaseLookupResult(null, skippedPreReleaseTag, null);
    }

    private static @Nullable JsonObject findRunnableJarAsset(@NotNull JsonArray assets, @NotNull String mcVersion) {
        JsonObject preferred = null;
        JsonObject fallback = null;

        for (JsonElement el : assets) {
            if (!el.isJsonObject()) {
                continue;
            }
            JsonObject asset = el.getAsJsonObject();
            String name = getString(asset, "name");
            if (name == null || !isRunnableServerJarAsset(name)) {
                continue;
            }
            String lower = name.toLowerCase(Locale.ROOT);
            if (lower.startsWith("sapling") && matchesMinecraftVersion(stripJarSuffix(name), mcVersion)) {
                return asset;
            }
            if (lower.startsWith("sapling") && preferred == null) {
                preferred = asset;
            } else if (fallback == null) {
                fallback = asset;
            }
        }
        return preferred != null ? preferred : fallback;
    }

    static boolean isRunnableServerJarAsset(@NotNull String assetName) {
        String lower = assetName.toLowerCase(Locale.ROOT);
        if (!lower.endsWith(".jar")) {
            return false;
        }
        return !lower.endsWith("-sources.jar")
            && !lower.endsWith("-javadoc.jar")
            && !lower.endsWith("-dev.jar")
            && !lower.endsWith("-bundler.jar")
            && !lower.endsWith("-server.jar")
            && !lower.endsWith("-mojmap.jar")
            && !lower.endsWith("-reobf.jar")
            && !lower.endsWith(".mixins.jar");
    }

    static boolean matchesMinecraftVersion(@NotNull String candidate, @NotNull String mcVersion) {
        String trimmed = candidate.trim();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        for (String prefix : new String[]{"sapling-", "sapling_", "sapling ", "leaves-", "v"}) {
            if (lower.startsWith(prefix)) {
                trimmed = trimmed.substring(prefix.length());
                lower = trimmed.toLowerCase(Locale.ROOT);
            }
        }
        if (lower.startsWith("v") && trimmed.length() > 1 && Character.isDigit(trimmed.charAt(1))) {
            trimmed = trimmed.substring(1);
        }
        if (!trimmed.startsWith(mcVersion)) {
            return false;
        }
        if (trimmed.length() == mcVersion.length()) {
            return true;
        }
        char boundary = trimmed.charAt(mcVersion.length());
        return boundary == '-' || boundary == '_' || boundary == '+' || boundary == ' ';
    }

    private static boolean looksLikeVersionedIdentifier(@NotNull String tag) {
        for (int i = 0; i < tag.length(); i++) {
            if (Character.isDigit(tag.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    private static @NotNull String stripJarSuffix(@NotNull String fileName) {
        return fileName.length() > 4 && fileName.toLowerCase(Locale.ROOT).endsWith(".jar")
            ? fileName.substring(0, fileName.length() - 4)
            : fileName;
    }

    static @Nullable String extractSha256(
        @Nullable String assetDigest,
        @Nullable String releaseBody,
        @NotNull String assetName
    ) {
        if (assetDigest != null) {
            String trimmed = assetDigest.trim();
            if (trimmed.regionMatches(true, 0, "sha256:", 0, 7)) {
                String hex = trimmed.substring(7).trim();
                if (HEX_64_PATTERN.matcher(hex).matches()) {
                    return hex.toLowerCase(Locale.ROOT);
                }
            } else if (HEX_64_PATTERN.matcher(trimmed).matches()) {
                return trimmed.toLowerCase(Locale.ROOT);
            }
        }

        if (releaseBody != null && !releaseBody.isBlank()) {
            String quotedAsset = Pattern.quote(assetName);
            Pattern namedLine = Pattern.compile("(?im)(?:([0-9a-f]{64})\\s+\\*?" + quotedAsset + "|" + quotedAsset + "[^\\n\\r0-9a-f]{1,32}([0-9a-f]{64}))");
            Matcher namedMatcher = namedLine.matcher(releaseBody);
            if (namedMatcher.find()) {
                String hex = namedMatcher.group(1) != null ? namedMatcher.group(1) : namedMatcher.group(2);
                return hex.toLowerCase(Locale.ROOT);
            }

            Matcher tableMatcher = TABLE_SHA256_PATTERN.matcher(releaseBody);
            if (tableMatcher.find()) {
                return tableMatcher.group(1).toLowerCase(Locale.ROOT);
            }
        }
        return null;
    }

    static @Nullable String extractCommitFromRelease(@NotNull String tagName, @Nullable String targetCommitish) {
        if (targetCommitish != null && HEX_COMMIT_PATTERN.matcher(targetCommitish.trim()).matches()) {
            return targetCommitish.trim().toLowerCase(Locale.ROOT);
        }
        int lastDash = tagName.lastIndexOf('-');
        if (lastDash >= 0 && lastDash + 1 < tagName.length()) {
            String tail = tagName.substring(lastDash + 1).trim();
            if (HEX_COMMIT_PATTERN.matcher(tail).matches()) {
                return tail.toLowerCase(Locale.ROOT);
            }
        }
        return null;
    }

    static boolean isSameCommit(@Nullable String currentCommit, @Nullable String releaseCommit) {
        if (currentCommit == null || releaseCommit == null) {
            return false;
        }
        String a = currentCommit.trim().toLowerCase(Locale.ROOT);
        String b = releaseCommit.trim().toLowerCase(Locale.ROOT);
        if (a.length() < 7 || b.length() < 7) {
            return false;
        }
        return a.startsWith(b) || b.startsWith(a);
    }

    static @NotNull String resolveDownloadUrl(@NotNull String browserDownloadUrl, @Nullable String configuredSource) {
        if (configuredSource == null || configuredSource.isBlank()) {
            return browserDownloadUrl;
        }
        String source = configuredSource.trim();
        if ("github".equalsIgnoreCase(source)
            || "application".equalsIgnoreCase(source)
            || "cloud".equalsIgnoreCase(source)) {
            return browserDownloadUrl;
        }
        if (source.startsWith("https://") || source.startsWith("http://")) {
            return source.endsWith("/") ? source + browserDownloadUrl : source + "/" + browserDownloadUrl;
        }
        LeavesLogger.LOGGER.warn("Unrecognized misc.auto-update.download-source '{}'; using direct GitHub URL.", source);
        return browserDownloadUrl;
    }

    static @NotNull String buildLocalJarFileName(@NotNull String tagName, @NotNull String assetName) {
        String safeTag = tagName.replaceAll("[^A-Za-z0-9._-]", "_");
        if (assetName.contains(safeTag)) {
            return assetName.replaceAll("[^A-Za-z0-9._-]", "_");
        }
        return "sapling-" + safeTag + ".jar";
    }

    static boolean isFileValidSha256(@NotNull Path file, @NotNull String expectedSha256Hex) {
        try (InputStream inputStream = Files.newInputStream(file)) {
            byte[] buffer = new byte[8192];
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            int numRead;
            while ((numRead = inputStream.read(buffer)) > 0) {
                sha256.update(buffer, 0, numRead);
            }
            return toHexString(sha256.digest()).equalsIgnoreCase(expectedSha256Hex);
        } catch (Exception e) {
            LeavesLogger.LOGGER.warn("Failed to validate SHA-256 of {}", file, e);
            return false;
        }
    }

    private static @Nullable String readCurrentLauncherLeavesclipVersion() {
        try (InputStream in = LeavesUpdateHelper.class.getResourceAsStream("/META-INF/leavesclip-version")) {
            if (in == null) {
                return null;
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).trim();
        } catch (IOException ignored) {
            return null;
        }
    }

    static @NotNull BundleCompatibility inspectLeavesclipBundle(
        @NotNull Path downloadedJar,
        @Nullable String currentLauncherLeavesclipVersion
    ) {
        try (ZipFile zip = new ZipFile(downloadedJar.toFile())) {
            if (zip.getEntry("META-INF/versions.list") == null || zip.getEntry("META-INF/libraries.list") == null) {
                return BundleCompatibility.INVALID_BUNDLE;
            }
            if (currentLauncherLeavesclipVersion != null) {
                ZipEntry versionEntry = zip.getEntry("META-INF/leavesclip-version");
                if (versionEntry == null) {
                    return BundleCompatibility.LAUNCHER_VERSION_CHANGED;
                }
                try (InputStream in = zip.getInputStream(versionEntry)) {
                    String downloadedVersion = new String(in.readAllBytes(), StandardCharsets.UTF_8).trim();
                    if (!currentLauncherLeavesclipVersion.equals(downloadedVersion)) {
                        return BundleCompatibility.LAUNCHER_VERSION_CHANGED;
                    }
                }
            }
            return BundleCompatibility.COMPATIBLE;
        } catch (IOException e) {
            return BundleCompatibility.INVALID_BUNDLE;
        }
    }

    private static @NotNull String toHexString(byte @NotNull [] bytes) {
        StringBuilder builder = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            builder.append(String.format("%02x", b));
        }
        return builder.toString();
    }

    private static @Nullable String getString(@NotNull JsonObject obj, @NotNull String key) {
        JsonElement el = obj.get(key);
        return el != null && !el.isJsonNull() && el.isJsonPrimitive() ? el.getAsString() : null;
    }

    private static boolean getBoolean(@NotNull JsonObject obj, @NotNull String key) {
        JsonElement el = obj.get(key);
        return el != null && !el.isJsonNull() && el.isJsonPrimitive() && el.getAsBoolean();
    }

    enum BundleCompatibility {
        COMPATIBLE,
        LAUNCHER_VERSION_CHANGED,
        INVALID_BUNDLE
    }

    record ReleaseLookupResult(
        @Nullable SaplingReleaseInfo release,
        @Nullable String skippedPreReleaseTag,
        @Nullable String errorMessage
    ) {}

    public record SaplingReleaseInfo(
        @NotNull String tagName,
        @NotNull String assetName,
        @NotNull String downloadUrl,
        @Nullable String sha256,
        boolean preRelease,
        boolean needUpdate
    ) {}
}
