package org.leavesmc.leaves.util;

import com.destroystokyo.paper.VersionHistoryManager;
import com.destroystokyo.paper.util.VersionFetcher;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonSyntaxException;
import com.mojang.logging.LogUtils;
import io.papermc.paper.ServerBuildInfo;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.jetbrains.annotations.NotNull;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.LeavesLogger;
import org.slf4j.Logger;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static io.papermc.paper.ServerBuildInfo.StringRepresentation.VERSION_SIMPLE;
import static net.kyori.adventure.text.Component.text;

public class LeavesVersionFetcher implements VersionFetcher {

    private static final Logger LOGGER = LogUtils.getClassLogger();
    private static final Gson GSON = new Gson();

    public static final String GITHUB_REPO = "BrokenDreamStar/Sapling";
    public static final String DOWNLOAD_PAGE = "https://github.com/BrokenDreamStar/Sapling/releases";

    public static final int DISTANCE_ERROR = -1;
    public static final int DISTANCE_UNKNOWN = -2;
    public static final int DISTANCE_AHEAD = -3;

    private static final int CONNECT_TIMEOUT_MS = 5_000;
    private static final int READ_TIMEOUT_MS = 8_000;

    static String buildUserAgent(@NotNull final ServerBuildInfo build) {
        return build.brandName() + "/" + build.asString(VERSION_SIMPLE) + " (https://github.com/" + GITHUB_REPO + ")";
    }

    @Override
    public long getCacheTime() {
        return 720000L;
    }

    private @Nullable Component getHistory() {
        final VersionHistoryManager.@Nullable VersionData data = VersionHistoryManager.INSTANCE.getVersionData();
        if (data == null) {
            return null;
        }
        final @Nullable String oldVersion = data.getOldVersion();
        if (oldVersion == null) {
            return null;
        }
        return text("Previous version: " + oldVersion, NamedTextColor.GRAY, TextDecoration.ITALIC);
    }

    @NotNull
    @Override
    public Component getVersionMessage() {
        final ServerBuildInfo build = ServerBuildInfo.buildInfo();
        final Component updateMessage;
        if (build.gitCommit().isEmpty() && build.buildNumber().isEmpty()) {
            updateMessage = text("You are running a development version without git commit metadata", NamedTextColor.YELLOW);
        } else {
            updateMessage = formatUpdateStatusComponent(resolveDistance(build));
        }
        final @Nullable Component history = this.getHistory();
        return history != null ? Component.textOfChildren(updateMessage, Component.newline(), history) : updateMessage;
    }

    public static void getUpdateStatusStartupMessage() {
        final ServerBuildInfo build = ServerBuildInfo.buildInfo();
        if (build.gitCommit().isEmpty() && build.buildNumber().isEmpty()) {
            LeavesLogger.LOGGER.info("Running development build without git version metadata.");
            return;
        }
        final int distance = resolveDistance(build);
        switch (distance) {
            case 0, DISTANCE_AHEAD -> {
                // Up to date or local ahead build: keep startup logs clean
            }
            case DISTANCE_UNKNOWN -> LeavesLogger.LOGGER.info(
                "Running custom or unpushed Sapling build ({}).",
                build.asString(VERSION_SIMPLE)
            );
            case DISTANCE_ERROR -> LeavesLogger.LOGGER.warn(
                "Could not fetch Sapling version information from GitHub ({}).",
                GITHUB_REPO
            );
            default -> {
                LeavesLogger.LOGGER.info(
                    "*** You are {} commit(s) behind the latest Sapling version for Minecraft {} ***",
                    distance,
                    build.minecraftVersionId()
                );
                LeavesLogger.LOGGER.info("*** Download updates from: {} ***", DOWNLOAD_PAGE);
            }
        }
    }

    static Component formatUpdateStatusComponent(final int distance) {
        return switch (distance) {
            case DISTANCE_ERROR -> text("Error obtaining version information from GitHub", NamedTextColor.YELLOW);
            case 0 -> text("You are running the latest version", NamedTextColor.GREEN);
            case DISTANCE_AHEAD -> text("You are running a development build ahead of upstream", NamedTextColor.GREEN);
            case DISTANCE_UNKNOWN -> text("Unknown version (custom or unpushed build)", NamedTextColor.YELLOW);
            default -> text("You are " + distance + " version(s) behind", NamedTextColor.YELLOW)
                .append(Component.newline())
                .append(text("Download the new version at: ")
                    .append(text(DOWNLOAD_PAGE, NamedTextColor.GOLD)
                        .hoverEvent(text("Click to open", NamedTextColor.WHITE))
                        .clickEvent(ClickEvent.openUrl(DOWNLOAD_PAGE))));
        };
    }

    private static int resolveDistance(@NotNull final ServerBuildInfo build) {
        final Optional<String> gitCommitOpt = build.gitCommit();
        if (gitCommitOpt.isEmpty()) {
            return DISTANCE_UNKNOWN;
        }
        final String currentCommit = gitCommitOpt.get();
        final boolean allowExperimental = LeavesConfig.mics != null
            && LeavesConfig.mics.autoUpdate != null
            && Boolean.TRUE.equals(LeavesConfig.mics.autoUpdate.allowExperimental);

        // If a published GitHub Release exists for this MC version, prefer comparing against it for release builds
        if (build.buildNumber().isPresent()) {
            final LeavesUpdateHelper.@Nullable SaplingReleaseInfo release =
                LeavesUpdateHelper.fetchLatestReleaseInfo(build.minecraftVersionId(), allowExperimental, currentCommit);
            if (release != null) {
                if (!release.needUpdate()) {
                    return 0;
                }
                final int releaseDistance = fetchCommitDistanceFromGitHub(GITHUB_REPO, release.tagName(), currentCommit, buildUserAgent(build));
                if (releaseDistance >= 0 || releaseDistance == DISTANCE_AHEAD) {
                    return releaseDistance;
                }
            }
        }

        boolean sawNetworkError = false;
        for (final String candidateBranch : candidateBranches(build.minecraftVersionId(), build.gitBranch().orElse(null))) {
            final int distance = fetchCommitDistanceFromGitHub(GITHUB_REPO, candidateBranch, currentCommit, buildUserAgent(build));
            if (distance >= 0 || distance == DISTANCE_AHEAD) {
                return distance;
            }
            if (distance == DISTANCE_ERROR) {
                sawNetworkError = true;
            }
        }
        return sawNetworkError ? DISTANCE_ERROR : DISTANCE_UNKNOWN;
    }

    static List<String> candidateBranches(@NotNull final String mcVersion, @Nullable final String recordedBranch) {
        final Set<String> branches = new LinkedHashSet<>();
        if (recordedBranch != null && !recordedBranch.isBlank() && !"HEAD".equalsIgnoreCase(recordedBranch)) {
            branches.add(recordedBranch.trim());
        }
        branches.add("ver/" + mcVersion);
        final String[] parts = mcVersion.split("[.-]");
        if (parts.length >= 2) {
            branches.add("ver/" + parts[0] + "." + parts[1]);
        }
        branches.add("main");
        return new ArrayList<>(branches);
    }

    public static int fetchCommitDistanceFromGitHub(
        @NotNull final String repo,
        @NotNull final String baseRef,
        @NotNull final String headCommit,
        @NotNull final String userAgent
    ) {
        final String url = "https://api.github.com/repos/%s/compare/%s...%s".formatted(repo, baseRef, headCommit);
        try {
            final HttpURLConnection connection = (HttpURLConnection) URI.create(url).toURL().openConnection();
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setRequestProperty("User-Agent", userAgent);
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            connection.connect();

            final int status = connection.getResponseCode();
            if (status == HttpURLConnection.HTTP_NOT_FOUND) {
                return DISTANCE_UNKNOWN;
            }
            if (status < 200 || status >= 300) {
                return DISTANCE_ERROR;
            }

            try (final BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))) {
                final JsonObject obj = GSON.fromJson(reader, JsonObject.class);
                return parseCompareDistance(obj);
            } catch (final JsonSyntaxException | NumberFormatException e) {
                LOGGER.warn("Error parsing JSON from GitHub compare API", e);
                return DISTANCE_ERROR;
            }
        } catch (final IOException | IllegalArgumentException e) {
            LOGGER.debug("Failed to query GitHub compare API ({})", url, e);
            return DISTANCE_ERROR;
        }
    }

    static int parseCompareDistance(@Nullable final JsonObject obj) {
        if (obj == null || !obj.has("status") || obj.get("status").isJsonNull()) {
            return DISTANCE_ERROR;
        }
        final String compareStatus = obj.get("status").getAsString();
        return switch (compareStatus) {
            case "identical" -> 0;
            case "ahead" -> DISTANCE_AHEAD;
            case "behind" -> obj.has("behind_by") ? obj.get("behind_by").getAsInt() : DISTANCE_ERROR;
            case "diverged" -> {
                final int behindBy = obj.has("behind_by") ? obj.get("behind_by").getAsInt() : 0;
                yield behindBy > 0 ? behindBy : DISTANCE_AHEAD;
            }
            default -> DISTANCE_ERROR;
        };
    }
}
