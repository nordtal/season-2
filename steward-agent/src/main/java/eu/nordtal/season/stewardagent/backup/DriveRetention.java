package eu.nordtal.season.stewardagent.backup;

import eu.nordtal.season.internalapi.agent.Retention;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/** Formats, parses and applies daily, weekly and monthly retention to UTC timestamped Drive run folders. */
final class DriveRetention {

    private static final DateTimeFormatter FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);

    private static final Pattern FOLDER_PATTERN = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}T\\d{6}Z$");

    private DriveRetention() {}

    /** Formats {@code instant} as a UTC run folder name ({@code YYYY-MM-DDTHHMMSSZ}). */
    static String formatRunFolder(final Instant instant) {
        return FORMATTER.format(instant);
    }

    /** Parses a UTC run folder name, returning empty for any non-timestamp folder name. */
    static Optional<Instant> parseRunFolder(final String name) {
        if (!FOLDER_PATTERN.matcher(name).matches()) {
            return Optional.empty();
        }
        try {
            return Optional.of(LocalDateTime.parse(name, FORMATTER).toInstant(ZoneOffset.UTC));
        } catch (final DateTimeParseException invalid) {
            return Optional.empty();
        }
    }

    /**
     * Returns the timestamped folder names that retention no longer keeps, ignoring non-timestamp folders.
     * Keeps the newest run per UTC day for {@code policy.daily()} days, {@code policy.weekly()} Sundays, and
     * {@code policy.monthly()} 1st-of-month dates, plus {@code alwaysKeep}.
     */
    static List<String> expiredFolders(
            final Collection<String> folderNames, final Retention policy, final String alwaysKeep) {
        final List<Entry> parsed = new ArrayList<>();
        for (final String name : folderNames) {
            parseRunFolder(name).ifPresent(instant -> parsed.add(new Entry(name, instant)));
        }
        parsed.sort(Comparator.comparing(Entry::instant).reversed().thenComparing(Entry::name));

        final Map<LocalDate, Entry> newestPerDay = new LinkedHashMap<>();
        for (final Entry entry : parsed) {
            final LocalDate day = entry.instant().atZone(ZoneOffset.UTC).toLocalDate();
            newestPerDay.putIfAbsent(day, entry);
        }

        final Set<String> keep = new HashSet<>();
        keep.add(alwaysKeep);
        int dailyKept = 0;
        int weeklyKept = 0;
        int monthlyKept = 0;
        for (final Map.Entry<LocalDate, Entry> dayEntry : newestPerDay.entrySet()) {
            final LocalDate day = dayEntry.getKey();
            boolean retained = false;
            if (dailyKept < policy.daily()) {
                dailyKept++;
                retained = true;
            }
            if (day.getDayOfWeek() == DayOfWeek.SUNDAY && weeklyKept < policy.weekly()) {
                weeklyKept++;
                retained = true;
            }
            if (day.getDayOfMonth() == 1 && monthlyKept < policy.monthly()) {
                monthlyKept++;
                retained = true;
            }
            if (retained) {
                keep.add(dayEntry.getValue().name());
            }
        }

        return parsed.stream()
                .map(Entry::name)
                .filter(name -> !keep.contains(name))
                .sorted()
                .toList();
    }

    private record Entry(String name, Instant instant) {}
}
