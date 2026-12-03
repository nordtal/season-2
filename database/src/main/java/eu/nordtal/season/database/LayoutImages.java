package eu.nordtal.season.database;

import eu.nordtal.season.messages.document.Document;
import java.util.List;
import java.util.OptionalLong;
import java.util.stream.Stream;
import org.jdbi.v3.core.Handle;

/** Validates {@code upload://} image references against stored {@code layout_image} rows. */
public final class LayoutImages {

    /** The address scheme of an image uploaded through Steward. */
    public static final String SCHEME = "upload://";

    private LayoutImages() {}

    /** Returns the stored image id of {@code address}, or empty if it is not a valid {@code upload://} reference. */
    public static OptionalLong idOf(final String address) {
        if (!address.startsWith(SCHEME)) {
            return OptionalLong.empty();
        }
        try {
            final long id = Long.parseLong(address.substring(SCHEME.length()));
            return id > 0 ? OptionalLong.of(id) : OptionalLong.empty();
        } catch (final NumberFormatException notAnId) {
            return OptionalLong.empty();
        }
    }

    /** Throws {@link IllegalArgumentException} if any {@code upload://} image in {@code document} is not stored. */
    public static void requireStored(final Handle handle, final Document document) {
        final List<String> uploads = document.allParts().stream()
                .flatMap(part -> Stream.concat(part.allMedia().stream(), Stream.ofNullable(part.thumbnail())))
                .filter(address -> address.startsWith(SCHEME))
                .toList();
        for (final String address : uploads) {
            final long id =
                    idOf(address).orElseThrow(() -> new IllegalArgumentException("no image is stored as " + address));
            if (handle.createQuery("SELECT count(*) FROM layout_image WHERE id = :id")
                            .bind("id", id)
                            .mapTo(Integer.class)
                            .one()
                    == 0) {
                throw new IllegalArgumentException("no image is stored as " + address);
            }
        }
    }
}
