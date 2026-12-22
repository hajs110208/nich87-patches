package app.voidhack.extension.applemusic.library;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Plans a restore that replaces the destination instead of merging into it. */
final class LibraryImportPlan {
    final List<LibraryBackup.Track> additions = new ArrayList<>();
    final List<LibraryBackup.Playlist> playlists = new ArrayList<>();
    /** Indices into destination.library of songs the backup does not contain. */
    final List<Integer> removedTracks = new ArrayList<>();
    /** Indices into destination.playlists of playlists the backup does not contain. */
    final List<Integer> removedPlaylists = new ArrayList<>();
    int unresolvedLibraryTracks;

    LibraryImportPlan(LibraryBackup source, LibraryBackup destination) {
        Set<String> present = new HashSet<>();
        for (LibraryBackup.Track track : destination.library) present.add(track.key());
        Set<String> wanted = new HashSet<>();
        for (LibraryBackup.Track track : source.library) {
            wanted.add(track.key());
            if (!present.add(track.key())) continue;
            if (track.catalogId.isEmpty()) unresolvedLibraryTracks++;
            else additions.add(track);
        }
        // A playlist-only export has no library section, so it must never empty the song library.
        if (!source.library.isEmpty()) {
            for (LibraryBackup.Playlist playlist : source.playlists) {
                for (LibraryBackup.Track track : playlist.tracks) wanted.add(track.key());
            }
            for (int i = 0; i < destination.library.size(); i++) {
                if (!wanted.contains(destination.library.get(i).key())) removedTracks.add(i);
            }
        }

        boolean[] kept = new boolean[destination.playlists.size()];
        for (LibraryBackup.Playlist playlist : source.playlists) {
            boolean found = false;
            for (int i = 0; i < kept.length; i++) {
                if (!kept[i] && playlist.sameContents(destination.playlists.get(i))) {
                    kept[i] = found = true;
                    break;
                }
            }
            for (LibraryBackup.Playlist planned : playlists) found |= playlist.sameContents(planned);
            if (!found) playlists.add(playlist);
        }
        for (int i = 0; i < kept.length; i++) {
            if (!kept[i]) removedPlaylists.add(i);
        }
    }
}
