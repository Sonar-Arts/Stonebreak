package com.stonebreak.openmason.assets.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.openmason.engine.rendering.sprite.SpriteMesher;
import com.openmason.main.systems.mcp.McpSchema;
import com.openmason.main.systems.mcp.McpTool;
import com.openmason.main.systems.mcp.McpToolRegistry;

import static com.openmason.main.systems.mcp.McpArgs.optBool;
import static com.openmason.main.systems.mcp.McpArgs.optDouble;
import static com.openmason.main.systems.mcp.McpArgs.optInt;
import static com.openmason.main.systems.mcp.McpArgs.optStringList;

/** {@code sbo_item_mesh}: sprite items -> generated 3D meshes inside their SBOs ({@link ItemMeshService}). */
public final class ItemMeshToolDefinitions {

    private final ItemMeshService service;
    private final ObjectMapper mapper;

    public ItemMeshToolDefinitions(ItemMeshService service, ObjectMapper mapper) {
        this.service = service;
        this.mapper = mapper;
    }

    public void registerAll(McpToolRegistry registry) {
        registry.register(new McpTool(
                "sbo_item_mesh",
                "Extrude item SBO sprites into real 3D meshes (native sprite mesher, voxel-compatible layout so "
                        + "held grips fit) and embed them as mesh.omo (SBO 1.13; every state too). items: objectIds, "
                        + "omit = all items. dry_run reports quads per sprite without writing; a write asks the "
                        + "user once for the whole batch.",
                McpSchema.of(mapper)
                        .strArray("items", "Item objectIds / SBO names; omit for every item SBO")
                        .bool("dry_run", "Report only (default false)")
                        .bool("merge", "Greedy-merge faces (default true; false = one quad per pixel face)")
                        .num("depth", "Thickness in model units (default 0.02 = one pixel)")
                        .intg("alpha_threshold", "Pixels below this alpha are empty (default 10)")
                        .intg("timeout_seconds", "Approval wait (default 60, max 240)")
                        .build(),
                args -> {
                    SpriteMesher.Params p = SpriteMesher.Params.voxelCompatible()
                            .withMerge(optBool(args, "merge", true))
                            .withAlphaThreshold(optInt(args, "alpha_threshold", 10));
                    if (args.hasNonNull("depth")) p = p.withDepth((float) optDouble(args, "depth", 0.02));
                    return service.convert(optStringList(args, "items"), p, optBool(args, "dry_run", false),
                            optInt(args, "timeout_seconds", 60));
                }));
    }
}
