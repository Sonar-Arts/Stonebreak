package com.stonebreak.openmason.assets.mcp;

import com.openmason.main.systems.io.AssetWriteService;
import com.openmason.main.systems.mcp.McpApprovals;
import com.openmason.main.systems.services.EditorServices;
import com.openmason.engine.rendering.sprite.SpriteMesher;
import com.stonebreak.openmason.catalog.AssetCatalog;
import com.stonebreak.openmason.catalog.AssetEntry;
import com.stonebreak.openmason.editor.StonebreakFileTypes;
import com.stonebreak.openmason.item.ItemMeshConverter;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code sbo_item_mesh}: generates the 3D meshes of item SBOs from their sprites ({@link ItemMeshConverter}) and
 * writes them into the SBOs (format 1.13 {@code mesh.omo}). Every target must sit in a writable root of the write
 * sandbox (the Stonebreak checkout); the whole batch is one approval dialog, and {@code dry_run} writes nothing.
 */
public final class ItemMeshService {

    private final EditorServices editorServices;
    private final AssetWriteService writes;
    private final AssetCatalog catalog = AssetCatalog.shared();

    public ItemMeshService(EditorServices editorServices, AssetWriteService writes) {
        this.editorServices = editorServices;
        this.writes = writes;
    }

    /**
     * @param items          objectIds / SBO names; null or empty = every item SBO the target ships
     * @param params         mesher parameters (null = voxel-compatible)
     * @param dryRun         plan and report only
     * @param timeoutSeconds approval wait
     */
    public Map<String, Object> convert(List<String> items, SpriteMesher.Params params, boolean dryRun,
                                       int timeoutSeconds) {
        if (!ItemMeshConverter.isAvailable()) {
            return failure("mesher_unavailable", SpriteMesher.unavailableReason());
        }
        List<AssetEntry> targets = new ArrayList<>();
        List<Map<String, Object>> errors = new ArrayList<>();
        if (items == null || items.isEmpty()) {
            for (AssetEntry e : catalog.listAll(true)) {
                if (e.kind() == AssetEntry.Kind.SBO && "item".equalsIgnoreCase(e.type())) targets.add(e);
            }
        } else {
            for (String id : items) {
                AssetEntry e = catalog.find(id);
                if (e == null || e.kind() != AssetEntry.Kind.SBO) {
                    errors.add(row(id, "not_found", "no SBO named '" + id + "' (see asset_list kind=sbo type=item)"));
                } else {
                    targets.add(e);
                }
            }
        }

        ItemMeshConverter converter = new ItemMeshConverter(params);
        List<ItemMeshConverter.Plan> plans = new ArrayList<>();
        List<Map<String, Object>> results = new ArrayList<>();
        for (AssetEntry e : targets) {
            try {
                if (!dryRun && writes != null) {
                    writes.sandbox().check(StonebreakFileTypes.SBO_KIND, e.sourcePath()); // IAE outside the roots
                }
                ItemMeshConverter.Plan plan = converter.plan(e.sourcePath());
                Map<String, Object> r = describe(e, plan);
                results.add(r);
                if (!plan.unchanged()) plans.add(plan);
            } catch (Exception ex) {
                errors.add(row(e.id(), "skipped", ex.getMessage()));
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("dry_run", dryRun);
        out.put("items", results);
        out.put("errors", errors);
        out.put("to_write", plans.size());
        if (dryRun || plans.isEmpty()) {
            out.put("written", 0);
            return out;
        }

        List<String> details = new ArrayList<>();
        details.add(plans.size() + " item SBO(s) get a generated 3D mesh (mesh.omo, SBO 1.13); textures, states, "
                + "clips, sounds and game data are kept as they are:");
        for (ItemMeshConverter.Plan p : plans) details.add("  " + p.sbo());
        Map<String, Object> declined = McpApprovals.confirm(
                editorServices != null ? editorServices.getApprovalGate() : null, "sbo_item_mesh",
                "An agent asks to write generated meshes into " + plans.size() + " item SBO(s)", details,
                timeoutSeconds);
        if (declined != null) {
            out.put("written", 0);
            out.put("declined", declined);
            return out;
        }
        int written = 0;
        for (ItemMeshConverter.Plan p : plans) {
            try {
                converter.write(p);
                written++;
            } catch (Exception ex) {
                errors.add(row(p.objectId(), "write_failed", ex.getMessage()));
            }
        }
        catalog.listAll(true);
        out.put("written", written);
        return out;
    }

    private static Map<String, Object> describe(AssetEntry e, ItemMeshConverter.Plan plan) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("id", plan.objectId());
        r.put("file", e.sourcePath().toString());
        r.put("unchanged", plan.unchanged());
        List<Map<String, Object>> sprites = new ArrayList<>();
        for (ItemMeshConverter.SpriteResult s : plan.sprites()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("state", s.state());
            m.put("size", s.width() + "x" + s.height());
            m.put("opaque_pixels", s.opaquePixels());
            m.put("quads", s.quads());
            m.put("triangles", s.triangles());
            m.put("omo_bytes", s.omoBytes());
            sprites.add(m);
        }
        r.put("sprites", sprites);
        return r;
    }

    private static Map<String, Object> row(String id, String status, String message) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("status", status);
        m.put("message", message);
        return m;
    }

    private static Map<String, Object> failure(String reason, String message) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("written", 0);
        m.put("reason", reason);
        m.put("message", message);
        return m;
    }
}
