package eu.nordtal.season.stewardagent.run;

import eu.nordtal.season.common.json.Json;
import eu.nordtal.season.internalapi.agent.UpdatePreviewWire;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** Computes deterministic SHA-256 plan preconditions and local-replacement fingerprints. */
final class PreconditionHash {

    private PreconditionHash() {}

    /** Computes an opaque SHA-256 precondition over canonical material plan facts, excluding clocks and prose. */
    static String compute(
            final List<String> scope,
            final @Nullable String seasonTag,
            final boolean seasonPrerelease,
            final Release.Standing standing,
            final UpdatePreviewWire.Coverage coverage,
            final List<UpdatePreviewWire.PreviewItem> items,
            final List<UpdatePreviewWire.LocalReplacement> localReplacements,
            final List<UpdatePreviewWire.PreviewFinding> findings) {
        final Map<String, Object> material = new LinkedHashMap<>();
        material.put("scope", scope.stream().sorted().toList());
        material.put("seasonTag", seasonTag);
        material.put("seasonPrerelease", seasonPrerelease);
        material.put("standing", standing.name());
        material.put("coverage", coverage.name());
        material.put(
                "items",
                items.stream()
                        .sorted(Comparator.comparing(UpdatePreviewWire.PreviewItem::workKey))
                        .map(PreconditionHash::canonicalItem)
                        .toList());
        material.put("localReplacements", localReplacements);
        material.put(
                "findings",
                findings.stream()
                        .map(PreconditionHash::canonicalFinding)
                        .sorted(Comparator.comparing(row -> Objects.toString(row.get("service"), "")
                                + "|" + row.get("outcome")
                                + "|" + Objects.toString(row.get("reason"), "")
                                + "|" + row.get("workKeys")))
                        .toList());
        final String localHash = sha256(Json.encode(localReplacements)).substring(0, 16);
        return "plan-" + sha256(Json.encode(material)) + "." + localHash;
    }

    /** Returns whether two preconditions carry different local-replacement fingerprints. */
    static boolean localReplacementsChanged(final String previousPrecondition, final String currentPrecondition) {
        final int prevDot = previousPrecondition.lastIndexOf('.');
        final int currDot = currentPrecondition.lastIndexOf('.');
        if (prevDot < 0 || currDot < 0) {
            return false;
        }
        return !previousPrecondition.substring(prevDot + 1).equals(currentPrecondition.substring(currDot + 1));
    }

    static String sha256(final String text) {
        try {
            final MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (final NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    private static Map<String, Object> canonicalItem(final UpdatePreviewWire.PreviewItem item) {
        final Map<String, Object> row = new LinkedHashMap<>();
        row.put("workKey", item.workKey());
        row.put("kind", item.kind().name());
        row.put("service", item.service());
        row.put("artifact", item.artifact());
        row.put("installed", item.installed());
        row.put("installedDigest", item.installedDigest());
        row.put("proposed", item.proposed());
        row.put("proposedFileName", item.proposedFileName());
        row.put("proposedDigest", item.proposedDigest());
        row.put("disposition", item.disposition().name());
        row.put("blockingReasons", item.blockingReasons());
        row.put("localReplacement", item.localReplacement());
        row.put("lookupStatus", item.lookupStatus());
        return row;
    }

    private static Map<String, Object> canonicalFinding(final UpdatePreviewWire.PreviewFinding finding) {
        final Map<String, Object> row = new LinkedHashMap<>();
        row.put("service", finding.service());
        row.put("workKeys", finding.workKeys());
        row.put("outcome", finding.outcome());
        row.put("reason", finding.reason());
        row.put("sourceFailure", finding.sourceFailure());
        return row;
    }
}
