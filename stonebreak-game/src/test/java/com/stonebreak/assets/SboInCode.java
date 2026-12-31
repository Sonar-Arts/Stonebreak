package com.stonebreak.assets;

import com.stonebreak.format.sbo.SBOParseResult;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Small {@code .sbo} files for tests: a manifest and what it names. */
public final class SboInCode {

    private SboInCode() {
    }

    /**
     * The file of an item whose picture is the text "omt".
     *
     * @param fields  more fields of its manifest ({@code "\"meshFile\": \"mesh.omo\""}), or ""
     * @param entries more of what is in it: a name, its bytes, a name, ...
     */
    public static byte[] item(String fields, Object... entries) {
        String manifest = """
                {"version": "1.13", "objectId": "test:item", "objectName": "Item", "objectType": "item", "objectPack": "test",
                 "checksum": "", "author": "junit", "textureFile": "texture.omt\"""" + (fields.isEmpty() ? "" : ", " + fields) + "}";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            put(zip, "manifest.json", manifest.getBytes(StandardCharsets.UTF_8));
            put(zip, "texture.omt", "omt".getBytes(StandardCharsets.UTF_8));
            for (int i = 0; i < entries.length; i += 2) put(zip, (String) entries[i], (byte[]) entries[i + 1]);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    /** {@link #item} as the game reads it. */
    public static SBOParseResult read(String fields, Object... entries) {
        try {
            return SBOParseResult.read(item(fields, entries), "test.sbo");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void put(ZipOutputStream zip, String name, byte[] bytes) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(bytes);
        zip.closeEntry();
    }
}
