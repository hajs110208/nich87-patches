package app.voidhack.extension.applemusic.library;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static app.voidhack.extension.applemusic.library.MusicReflection.call;
import static app.voidhack.extension.applemusic.library.MusicReflection.text;

final class LibraryTransfer {
    private final MusicLibrary music;
    private final Map<String, Object> knownTracks = new HashMap<>();

    LibraryTransfer(AtomicBoolean cancelled) throws ReflectiveOperationException, IOException {
        music = new MusicLibrary(cancelled);
    }

    LibraryBackup export(boolean includeLibrary) throws ReflectiveOperationException, IOException {
        int revision = (Integer) call(music.nativeLibrary, "libraryRevisionNumber");
        List<LibraryBackup.Track> songs = includeLibrary ? tracks(music.songs()) : Collections.emptyList();
        List<LibraryBackup.Playlist> playlists = new ArrayList<>();
        for (Object playlist : music.playlists()) {
            music.checkCancelled();
            playlists.add(new LibraryBackup.Playlist(text(playlist, "getTitle"), text(playlist, "getDescription"),
                    tracks(music.playlistSongs(playlist))));
        }
        if (revision != (Integer) call(music.nativeLibrary, "libraryRevisionNumber")) {
            throw new LibraryFailure("library_changed");
        }
        return new LibraryBackup(songs, playlists);
    }

    static final class Result {
        final int added, created, existing, skipped, unresolvedPlaylists, removedSongs, removedPlaylists;
        Result(int added, int created, int existing, int skipped, int unresolvedPlaylists,
                int removedSongs, int removedPlaylists) {
            this.added = added;
            this.created = created;
            this.existing = existing;
            this.skipped = skipped;
            this.unresolvedPlaylists = unresolvedPlaylists;
            this.removedSongs = removedSongs;
            this.removedPlaylists = removedPlaylists;
        }
    }

    Result restore(LibraryBackup backup) throws ReflectiveOperationException, IOException {
        // Snapshot the destination with its native items, so removals can only hit
        // what existed before this import and never anything it just added.
        int revision = (Integer) call(music.nativeLibrary, "libraryRevisionNumber");
        List<Object> songItems = music.songs();
        List<LibraryBackup.Track> songs = tracks(songItems);
        List<Object> playlistItems = music.playlists();
        List<LibraryBackup.Playlist> existing = new ArrayList<>();
        for (Object playlist : playlistItems) {
            music.checkCancelled();
            existing.add(new LibraryBackup.Playlist(text(playlist, "getTitle"), text(playlist, "getDescription"),
                    tracks(music.playlistSongs(playlist))));
        }
        if (revision != (Integer) call(music.nativeLibrary, "libraryRevisionNumber")) {
            throw new LibraryFailure("library_changed");
        }
        LibraryImportPlan plan = new LibraryImportPlan(backup, new LibraryBackup(songs, existing));
        int skipped = plan.unresolvedLibraryTracks;
        music.addLibraryTracks(plan.additions);
        int created = 0;
        int unresolvedPlaylists = 0;
        Set<String> unresolvedNames = new HashSet<>();
        for (LibraryBackup.Playlist playlist : plan.playlists) {
            music.checkCancelled();
            List<Object> tracks = new ArrayList<>();
            boolean complete = true;
            for (LibraryBackup.Track track : playlist.tracks) {
                Object item = knownTracks.get(track.key());
                if (item != null) tracks.add(item);
                else if (!track.catalogId.isEmpty()) tracks.add(MusicLibrary.catalogSong(track));
                else { skipped++; complete = false; }
            }
            if (!complete) { unresolvedPlaylists++; unresolvedNames.add(playlist.name); continue; }
            long id = music.createPlaylist(playlist, tracks);
            LibraryBackup.Playlist saved = new LibraryBackup.Playlist(playlist.name, playlist.description,
                    tracks(music.playlistSongs(id)));
            if (!playlist.sameContents(saved)) {
                throw new LibraryFailure("playlist_mismatch");
            }
            created++;
        }
        // Remove last: a failure or stop above leaves the previous library intact.
        Set<Long> removedIds = new HashSet<>();
        for (int index : plan.removedPlaylists) {
            music.checkCancelled();
            Object playlist = playlistItems.get(index);
            // Keep the old copy when its replacement could not be rebuilt.
            if (unresolvedNames.contains(existing.get(index).name) || !MusicLibrary.isRemovablePlaylist(playlist)) continue;
            long id = (Long) call(playlist, "getPersistentId");
            music.deletePlaylist(id);
            removedIds.add(id);
        }
        if (!removedIds.isEmpty()) {
            for (Object playlist : music.playlists()) {
                if (removedIds.contains((Long) call(playlist, "getPersistentId"))) {
                    throw new LibraryFailure("playlist_not_removed");
                }
            }
        }
        for (int index : plan.removedTracks) {
            music.deleteTrack((Long) call(songItems.get(index), "getPersistentId"));
        }
        return new Result(plan.additions.size(), created, backup.playlists.size() - plan.playlists.size(), skipped,
                unresolvedPlaylists, plan.removedTracks.size(), removedIds.size());
    }

    private List<LibraryBackup.Track> tracks(List<Object> items) throws ReflectiveOperationException {
        List<LibraryBackup.Track> result = new ArrayList<>(items.size());
        for (Object item : items) {
            music.checkCancelled();
            String catalogId = text(item, "getSubscriptionStoreId");
            if (!catalogId.matches("[1-9][0-9]{0,18}")) catalogId = "";
            LibraryBackup.Track track = new LibraryBackup.Track(catalogId, text(item, "getTitle"),
                    text(item, "getArtistName"), text(item, "getCollectionName"), (Integer) call(item, "getContentType") == 2);
            result.add(track);
            knownTracks.put(track.key(), item);
        }
        return result;
    }
}
