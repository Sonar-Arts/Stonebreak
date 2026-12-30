package com.stonebreak.openmason.assets.mcp;

import com.openmason.engine.format.sound.SoundData;
import com.openmason.engine.format.sound.SoundDef;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The sounds of a draft as they are saved: embedded samples lie at {@code sounds/<event>_<n>.<extension>}, counted per
 * event in the order of the list, so a sample moves when its event is renamed.
 *
 * @param data  the manifest section (checksums are left to the serializer), or null when there are no sounds
 * @param bytes the embedded samples by the entry {@code data} names; a sample that is missing has a null value
 */
record DraftSounds(SoundData data, Map<String, byte[]> bytes) {

    /** {@code data} under the names a save gives it, its samples taken from {@code embedded}. */
    static DraftSounds of(SoundData data, Map<String, byte[]> embedded) {
        if (data == null || data.sounds().isEmpty()) return new DraftSounds(null, Map.of());
        List<SoundDef> defs = new ArrayList<>();
        Map<String, byte[]> bytes = new LinkedHashMap<>();
        Map<String, Integer> samples = new HashMap<>();
        for (SoundDef d : data.sounds()) {
            String event = d.event().trim();
            String entry = null, checksum = null, resource = null;
            if (d.isEmbedded()) {
                int index = samples.merge(event, 1, Integer::sum) - 1;
                entry = "sounds/" + event + "_" + index + "." + extension(d.filename());
                checksum = "";
                bytes.put(entry, embedded == null ? null : embedded.get(d.filename()));
            } else {
                resource = d.resourcePath().trim();
            }
            defs.add(new SoundDef(event, entry, checksum, resource, d.volume(), d.pitchMin(), d.pitchMax(), d.variation()));
        }
        return new DraftSounds(new SoundData(defs), bytes);
    }

    /** Null when the sounds can be saved. What a {@link SoundDef} itself refuses (no event, no volume, a pitch range turned round) cannot get here. */
    String problem() {
        if (data == null) return null;
        for (SoundDef d : data.sounds()) {
            if (d.isEmbedded()) {
                byte[] sample = bytes.get(d.filename());
                if (sample == null || sample.length == 0) return "Sound '" + d.event() + "' has no audio file picked.";
            } else if (!d.resourcePath().startsWith("/")) {
                return "Sound '" + d.event() + "' resource path must be absolute"
                        + " (start with /), e.g. /sounds/GrassWalk.wav.";
            }
        }
        return null;
    }

    private static String extension(String filename) {
        int dot = filename.lastIndexOf('.');
        return dot >= 0 && dot < filename.length() - 1 ? filename.substring(dot + 1) : "wav";
    }
}
