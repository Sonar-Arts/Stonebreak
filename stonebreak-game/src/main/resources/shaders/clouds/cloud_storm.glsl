// The body of a storm (StormBody in native/src/weather/storms.hpp): towers, each of its own height and girth, that lean
// and bulge, and where the tallest meets the ceiling an anvil that spreads downwind from it, thick at the tower and thin
// at its edge. These say how much of the noise shows, over a rim a billow wide; the noise draws the outline. Every storm
// reads a part of the noise of its own, so no two have the same billows.
//
// Part of cloud_shape.glsl. Set by CloudStorms.

const int STORM_VECTORS = 15;
const int STORM_CORES = 6;
const int STORMS_MAX = 24;          // CloudStorms.MAX
// x, z, base, strength / lean x, z, anvil's top, depth / its wind x, z, length, width / noise x, z, reach of the towers,
// of it all / the towers: x, z, radius, top / a supercell's: 1 in one, angle, twist, pouches / wall cloud x, z, radius, bottom
// / way to the rain x, z, shelf's radius, share / grooves' depth, length, blocks to the rain, the anvil's strength
// / the bell at its foot: radius, height, the waist's share of the radius over it, length of the tail cloud.
uniform vec4 u_storms[STORMS_MAX * STORM_VECTORS];

// Blocks over which a tower, and the anvil's edge, top and underside, go from none of the noise to all of it.
const float TOWER_RIM = 95.0;
const float ANVIL_RIM = 260.0;
const float SUPER_ANVIL_RIM = 150.0;
const float ANVIL_RIM_TOP = 36.0;
const float ANVIL_RIM_UNDER = 80.0;
// The most of the noise that shows: some always stands out, or the middle would be a smooth block.
const float STORM_COVER = 0.93;
// Towers melt into each other over this many blocks.
const float TOWER_MELT = 45.0;
// A slow noise swells and pinches the towers by up to this many blocks, over about this many.
const float SWELL = 85.0;
const float SWELL_TILE = 1024.0;
// ...and by never more than this.
const float SWELL_MOST = 1.4 * SWELL;
// How far from a tower's column (towerAway) there may still be cloud of it, and how near to a storm's towers a ray looks at
// each of them for itself (stormClear).
const float TOWER_SLACK = SWELL_MOST + 0.5 * TOWER_RIM + 0.5 * TOWER_MELT;
const float TOWERS_NEAR = 80.0;
// How far the anvil hangs down round its tower, and how far its edge droops.
const float ANVIL_ROOT = 120.0;
const float ANVIL_DROOP = 26.0;
// The billows' noise in the creases between them, and where they bulge.
const vec2 CREASE = vec2(0.20, 0.70);
// How deep the creases between puffs are cut into it all.
const float STORM_CARVE = 0.81;
// Height fractions between which rain cloud turns into the white cloud of the towers, and how much of it is left there.
const vec2 STORM_PALE = vec2(0.10, 0.50);
const float STORM_PALE_WET = 0.15;
// The same of a supercell, whose swept foot catches more light.
const vec2 SUPER_PALE = vec2(0.03, 0.36);
// Its foot, swept smooth by the wind that turns it: its rim, how deep its creases are and how far its billows are filled up.
const float SWEPT_RIM = 66.0;
const float SWEPT_CARVE = 0.38;
const float SWEPT_FILL = 0.45;
// Where in a plate of it the next one's lip begins, and how much of the sky that hides.
const float PLATE_LIP = 0.72;
const float PLATE_SHADE = 0.55;
// The tail cloud's thickness at the wall cloud and at its tip.
const vec2 TAIL = vec2(34.0, 8.0);
// How many times as fast as its sides the flat base of a supercell cuts the noise off.
const float BASE_CUT = 3.0;
// The shelf cloud: the height of its middle, half its depth and width, its rim, and how much closer its tiers lie.
const float SHELF_Y = 192.0;
const float SHELF_DEEP = 34.0;
const float SHELF_WIDE = 105.0;
const float SHELF_RIM = 40.0;
const float SHELF_TIERS = 2.6;
// Mammatus: blocks a tile of its noise spans, four pouches, and the rim that keeps them round.
const float POUCH_TILE = 360.0;
const float POUCH_RIM = 34.0;
// How far the anvil's billows are filled up behind the pouches.
const float ANVIL_WHOLE = 0.65;
// The wind draws the anvil's noise out by this much.
const float ANVIL_COMB = 0.35;
const float SUPER_ANVIL_COMB = 0.65;
const float ANVIL_SIGMA_NEAR = 0.100;
const float ANVIL_SIGMA_FAR = 0.030;

// Where along the anvil's oval a place q from the storm's middle is: 0 its middle, 1 its edge. half = half its width there.
float anvilOval(int at, vec2 q, out float halfWidth) {
    vec4 w = u_storms[at + 2];
    halfWidth = 1.0;
    if (w.z < 1.0) return 1e3;
    float along = dot(q, w.xy), aside = dot(q, vec2(-w.y, w.x));
    // A supercell's stands out against the wind too.
    float back = (1.4 + 1.1 * u_storms[at + 10].x) * u_storms[at + 4].z;
    float halfLength = 0.5 * (w.z + back);
    // It fans out as it goes.
    float a = (along + back - halfLength) / halfLength;
    halfWidth = 0.5 * w.w * mix(0.70, 1.15, smoothstep(-1.0, 0.6, a));
    return length(vec2(a, aside / halfWidth));
}

// The two storms a column (at the shear's pivot, render space) may have a part of, as one number; 0 = none.
float stormsAt(vec2 u) {
    int first = 0, second = 0;
    float a = 1.0, b = 1.0;
    for (int i = 0; i < u_stormCount; i++) {
        int at = i * STORM_VECTORS;
        vec2 q = u - u_storms[at].xy;
        float d = length(q);
        vec4 n = u_storms[at + 3];
        if (d > n.w) continue;
        float halfWidth;
        float oval = anvilOval(at, q, halfWidth) * halfWidth / (halfWidth + 0.6 * ANVIL_RIM);
        float e = min(d / n.z, oval);
        if (e < a) {
            b = a;
            second = first;
            a = e;
            first = i + 1;
        } else if (e < b) {
            b = e;
            second = i + 1;
        }
    }
    return float(first + 32 * second);
}

// `fill` = how far its billows are filled up.
// Cloud whose surface lies `away` blocks off (inside: below 0), as the noise at (xz, ny) draws it, over a rim this wide.
void stormSolid(vec2 xz, float ny, float away, float rim, float carve, float fill, float strength, float h, float clip, float wet,
        float footprint, int detail, inout CloudSample o, inout bool covered) {
    float cover = min(0.5 - away / rim, STORM_COVER) - (1.0 - strength);
    if (cover <= -0.5 || clip <= 0.0) return;
    vec2 curl = cloudCurl(xz);
    float billow = mix(cloudBillows(xz, curl, ny, footprint), 1.0, fill);
    float d = billow - (1.0 - cover);
    if (d <= -0.5 * carve) return;
    covered = true;
    float inside = smoothstep(BILLOW_RIM, BILLOW_CORE, d);
    d = cloudCarve(d, carve, 1.0, xz, curl, ny, h, footprint, detail);
    if (d <= 0.0) return;
    o.density = clip * min(d / SHAPE_EDGE, 1.0);
    o.height = h;
    o.inside = inside;
    // Rain cloud shows its billows by their rims already.
    o.bulge = max(smoothstep(CREASE.x, CREASE.y, billow), wet);
    o.wet = o.storm = wet;
    o.sigma = cloudSigma(wet, wet);
    o.solid = solidAt(d, 1.0);
}

// How far off a tower is: a column with a round head.
float towerAway(vec4 c, float r, vec2 q, float y) {
    float d = length(q - c.xy), neck = c.w - r;
    return (y > neck ? length(vec2(d, y - neck)) : d) - r;
}

float stormHeight(int at, float y) {
    float base = u_storms[at].z;
    return clamp((y - base) / (max(CLOUD_LOW_TOP, u_storms[at + 4].w) - base), 0.0, 1.0);
}

float swellAt(vec2 xz, float y, float footprint) {
    vec3 slow = vec3(xz.x, 1.6 * (y - u_shapeDrift.y), xz.y) / SWELL_TILE;
    return SWELL * 2.8 * (0.5 - textureLod(u_shapeNoise, slow, noiseLod(u_shapeNoise, SWELL_TILE, footprint)).g);
}

// A supercell's great tower. Its foot is a bell of plates that the turning air has swept smooth, each with a sharp lip,
// wound up it like a screw; over a waist the cauliflower begins, and it widens again toward the anvil. Under the bell hang
// the wall cloud and its tail, which points to the rain. It turns, all of a piece, and the noise is wound round it.
void greatTowerAt(int at, vec2 q, float y, float footprint, int detail, inout CloudSample o, inout bool covered) {
    vec4 body = u_storms[at], own = u_storms[at + 3], core = u_storms[at + 4], turn = u_storms[at + 10];
    vec4 wall = u_storms[at + 11], groove = u_storms[at + 13], bell = u_storms[at + 14];
    vec2 ahead = u_storms[at + 12].xy;
    if (y < wall.w - 8.0 || length(q) > max(1.3 * bell.x + bell.w, 1.3 * core.z + SWELL) + TOWER_RIM) return;
    float h = stormHeight(at, y), up = (y - body.z) / bell.y;
    float swept = 1.0 - smoothstep(0.75, 1.40, up);
    // The bell reaches out most away from the rain, where the air flows in.
    float skirt = pow(1.0 - clamp(up, 0.0, 1.0), 1.7), flare = bell.x - core.z * bell.z;
    vec2 v = q + ahead * 0.45 * flare * skirt;
    float rim = mix(TOWER_RIM, SWEPT_RIM, swept);
    float radius = core.z * mix(bell.z, 1.0, smoothstep(0.9, 2.6, up));
    // Under the base hang the wall cloud and its tail, which no noise moves.
    float hangs = 1e4;
    if (y < body.z + 60.0) {
        float down = clamp((y - wall.w) / max(body.z - wall.w, 1.0), 0.0, 1.0);
        vec2 w = q - wall.xy;
        hangs = max(length(w) - wall.z * mix(0.72, 1.0, down), BASE_CUT * (wall.w + 8.0 - y));
        if (bell.w > 0.0) {
            float t = clamp(dot(w, ahead) / bell.w, 0.0, 1.0);
            hangs = min(hangs, length(vec2(length(w - ahead * bell.w * t), 1.5 * (y - mix(wall.w + 24.0, body.z + 4.0, t))))
                    - mix(TAIL.x, TAIL.y, t));
        }
    }
    // Nowhere near it, whatever the noise says: this is asked far more often than there is cloud.
    float nearest = max(towerAway(core, radius + flare * skirt * (1.0 + 0.010 * SWELL_MOST), v, y) - SWELL_MOST * mix(1.0, 0.45, swept),
            BASE_CUT * (body.z + 10.0 - y));
    if (min(nearest, hangs) > 0.5 * rim) return;
    float angle = turn.y + turn.z * (y - body.z);
    float c = cos(angle), s = sin(angle);
    vec2 r = vec2(c * v.x + s * v.y, c * v.y - s * v.x);
    vec2 xz = r + own.xy;
    // A plate's lip stands out most, and it draws in above it, to under the next one's.
    // A slow noise makes them uneven: here a plate juts out, there it sinks into the next.
    float swell = swellAt(xz, y, footprint), plate = 0.0;
    float away = towerAway(core, radius + flare * skirt * (1.0 - 0.010 * swell), v, y);
    if (swept > 0.0 && dot(r, r) > 1.0) {
        plate = fract((y - body.z) / groove.y + atan(r.y, r.x) / 6.2831853 + 0.012 * swell);
        plate = (plate - smoothstep(PLATE_LIP, 1.0, plate)) * clamp(0.6 + 0.022 * swell, 0.1, 1.3);
    }
    away += groove.x * plate * swept + swell * mix(1.0, 0.45, swept);
    // Its base is flat.
    away = min(max(away, BASE_CUT * (body.z + 10.0 - y)), hangs);
    if (away > 0.5 * rim) return;
    float wet = mix(1.0, STORM_PALE_WET, smoothstep(SUPER_PALE.x, SUPER_PALE.y, h));
    stormSolid(xz, y, away, rim, mix(STORM_CARVE, SWEPT_CARVE, swept), SWEPT_FILL * swept, body.w, h,
            cloudGroundClip(cloudGroundAt(q + body.xy), y), wet, footprint, detail, o, covered);
    // Under the next plate's lip it is dark.
    o.bulge *= 1.0 - PLATE_SHADE * swept * plate;
}

// The shelf cloud: a low arc in tiers before the rain, where its cold air lifts the warm.
void shelfAt(int at, vec2 q, float y, float footprint, int detail, inout CloudSample o, inout bool covered) {
    vec4 body = u_storms[at], own = u_storms[at + 3], shelf = u_storms[at + 12];
    if (shelf.w <= 0.0 || y > SHELF_Y + 2.0 * SHELF_DEEP) return;
    vec2 v = q - shelf.xy * u_storms[at + 13].z;
    float out_ = length(v);
    if (abs(out_ - shelf.z) > 2.2 * SHELF_WIDE) return;
    float angle = atan(shelf.x * v.y - shelf.y * v.x, dot(shelf.xy, v));
    // Its foot runs ahead.
    float ahead = out_ - shelf.z - 0.8 * (SHELF_Y - y);
    float away = SHELF_DEEP * (length(vec2(ahead / SHELF_WIDE, (y - SHELF_Y) / SHELF_DEEP)) - 1.0);
    away += 1.2 * SHELF_DEEP * (1.0 - shelf.w * smoothstep(1.25, 0.55, abs(angle)));
    if (away > 0.5 * SHELF_RIM) return;
    vec2 xz = own.xy + vec2(0.45 * angle * shelf.z, out_);
    stormSolid(xz, SHELF_TIERS * y, away, SHELF_RIM, 0.45 * STORM_CARVE, 0.0, body.w, 0.12 + 0.1 * smoothstep(SHELF_Y - SHELF_DEEP,
            SHELF_Y + SHELF_DEEP, y), cloudGroundClip(cloudGroundAt(q + body.xy), y), 0.8, footprint, detail, o, covered);
}

void towersAt(int at, vec2 q, float y, float footprint, int detail, inout CloudSample o, inout bool covered) {
    vec4 body = u_storms[at];
    vec4 own = u_storms[at + 3];
    if (length(q) > own.z) return;
    bool super = u_storms[at + 10].x > 0.5;
    if (super) {
        greatTowerAt(at, q, y, footprint, detail, o, covered);
        if (o.density <= 0.0) shelfAt(at, q, y, footprint, detail, o, covered);
        if (o.density > 0.0) return;
    }
    if (y <= body.z) return;
    float away = 1e4;
    for (int k = super ? 1 : 0; k < STORM_CORES; k++) {
        vec4 c = u_storms[at + 4 + k];
        float d = towerAway(c, c.z, q, y);
        float t = max(TOWER_MELT - abs(away - d), 0.0) / TOWER_MELT;
        away = min(away, d) - 0.25 * TOWER_MELT * t * t;
    }
    if (away > 0.5 * TOWER_RIM + SWELL) return;
    vec2 xz = q + own.xy;
    away += swellAt(xz, y, footprint);
    float h = stormHeight(at, y);
    float clip = cloudGroundClip(cloudGroundAt(q + body.xy), y) * smoothstep(0.0, 24.0, y - body.z);
    stormSolid(xz, y, away, TOWER_RIM, STORM_CARVE, 0.0, body.w, h, clip,
            mix(1.0, STORM_PALE_WET, smoothstep(STORM_PALE.x, STORM_PALE.y, h)), footprint, detail, o, covered);
}

void anvilAt(int at, vec2 q, float y, float footprint, int detail, inout CloudSample o, inout bool covered) {
    vec4 body = u_storms[at], shape = u_storms[at + 1], wind = u_storms[at + 2], own = u_storms[at + 3];
    float pouches = u_storms[at + 10].w, strength = u_storms[at + 13].w;
    if (wind.z < 1.0 || y > shape.z + ANVIL_RIM_TOP || y < shape.z - shape.w - 1.7 * ANVIL_ROOT - ANVIL_RIM_UNDER - pouches) return;
    float halfWidth;
    float e = anvilOval(at, q, halfWidth);
    float super = u_storms[at + 10].x, edge = mix(ANVIL_RIM, SUPER_ANVIL_RIM, super);
    float outward = (e - 1.0) * halfWidth;
    if (outward > 0.5 * edge) return;
    float r = u_storms[at + 4].z;
    // The tower widens into it.
    float root = (1.0 + 0.7 * super) * exp(-max(length(q) - 0.8 * r, 0.0) / ((0.8 + 0.3 * super) * r));
    float top = shape.z - ANVIL_DROOP * e * e;
    float under = shape.z - shape.w * mix(1.0, mix(0.45, 0.75, super), min(e, 1.0)) - ANVIL_ROOT * root;
    float rim = ANVIL_RIM_UNDER;
    float pouched = 0.0, bulge = 1.0;
    if (pouches > 0.0 && y < under + 2.0 * pouches) {
        float n = puffs(textureLod(u_detailNoise, vec3(q.x, own.x, q.y) / POUCH_TILE, noiseLod(u_detailNoise, POUCH_TILE,
                max(footprint, 0.12 * POUCH_TILE))).r) - puffs(u_detailMean);
        float where = smoothstep(0.10, 0.35, e) * (1.0 - smoothstep(0.75, 1.0, e));
        under -= 3.0 * pouches * n * where;
        rim = mix(rim, POUCH_RIM, where);
        pouched = where * (1.0 - smoothstep(0.5 * pouches, 2.0 * pouches, y - under));
        bulge = smoothstep(-0.16, 0.14, n);
    }
    float cover = min(0.5 - outward / edge, min(0.5 - (y - top) / ANVIL_RIM_TOP, 0.5 - (under - y) / rim));
    cover = min(cover, STORM_COVER) - (1.0 - strength);
    if (cover <= -0.3) return;
    // A supercell's is thick and knuckled round its edge, but where the wind draws it out.
    float thin = smoothstep(0.45 + 0.20 * super, 1.05, e) * mix(1.0, smoothstep(0.35, 0.80, dot(q, wind.xy) / wind.z), super);
    // Along the wind and across it.
    vec2 xz = own.xy + vec2(mix(ANVIL_COMB, SUPER_ANVIL_COMB, super) * dot(q, wind.xy), dot(q, vec2(-wind.y, wind.x)));
    vec2 curl = cloudCurl(xz);
    // Where pouches hang there are no billows for them to drown in.
    float carve = STORM_CARVE * mix(1.0, 0.3, max(thin, pouched));
    float billow = cloudBillows(xz, curl, y, footprint);
    float d = mix(billow, 1.0, ANVIL_WHOLE * pouched) - (1.0 - cover);
    if (d <= -0.5 * carve) return;
    covered = true;
    float inside = smoothstep(BILLOW_RIM, BILLOW_CORE, d);
    float h = stormHeight(at, y);
    d = cloudCarve(d, carve, 1.0, xz, curl, y, h, footprint, detail);
    if (d <= 0.0) return;
    o.density = min(d / mix(SHAPE_EDGE, 0.35, thin), 1.0);
    o.height = h;
    o.sigma = mix(ANVIL_SIGMA_NEAR, ANVIL_SIGMA_FAR, thin);
    o.solid = mix(solidAt(d, 1.0), 1.0, thin);
    o.inside = inside;
    o.bulge = mix(smoothstep(CREASE.x, CREASE.y, billow), bulge, pouched);
    o.wet = o.storm = STORM_PALE_WET;
}

// The storms `code` (stormsAt) at height y over the column u at the shear's pivot.
void stormBodyAt(float code, vec2 u, float y, float footprint, int detail, inout CloudSample o, inout bool covered) {
    int pair = int(code + 0.5);
    for (int k = 0; k < 2 && pair > 0; k++) {
        int i = (pair & 31) - 1;
        pair >>= 5;
        if (i < 0 || i >= u_stormCount) continue;
        int at = i * STORM_VECTORS;
        vec2 q = u - u_storms[at].xy - u_storms[at + 1].xy * (y - u_storms[at].z);
        towersAt(at, q, y, footprint, detail, o, covered);
        if (o.density <= 0.0) anvilAt(at, q, y, footprint, detail, o, covered);
        if (o.density > 0.0) return;
    }
}

// Blocks along the ray to where a height `over` blocks above a part of a storm comes down to it: 0 where it is not above.
float stormFall(float over, float dirY, float bend) {
    return over > 0.0 ? cloudFall(over, dirY, bend) : 0.0;
}

// The same, to the towers of the storm at `at` and all that hangs from them. q = the place from its middle at height y; over
// the ground a ray comes nearer to it by `rate` a block at most.
float towersClear(int at, vec2 q, float y, float dirY, float bend, float rate) {
    vec4 body = u_storms[at];
    bool super = u_storms[at + 10].x > 0.5;
    float off = length(q) - u_storms[at + 3].z;
    if (off > TOWERS_NEAR) return off / rate;
    // The foot of a supercell, its shelf and its walls are anywhere in reach: up to here.
    float clear = super ? max(off / rate, stormFall(y - body.z - u_storms[at + 14].y, dirY, bend)) : 1e5;
    for (int k = 0; k < STORM_CORES && clear > 0.0; k++) {
        vec4 c = u_storms[at + 4 + k];
        clear = min(clear, max((length(q - c.xy) - c.z * max(1.0, k == 0 && super ? u_storms[at + 14].z : 1.0) - TOWER_SLACK) / rate,
                stormFall(y - c.w - TOWER_SLACK, dirY, bend)));
    }
    return clear;
}

// ...and to its anvil.
float anvilClear(int at, vec2 q, float y, float dirY, float bend, float rate) {
    vec4 shape = u_storms[at + 1], wind = u_storms[at + 2], turn = u_storms[at + 10];
    if (wind.z < 1.0) return 1e5;
    float under = shape.z - shape.w - 1.7 * ANVIL_ROOT - ANVIL_RIM_UNDER - turn.w;
    float level = y < under ? cloudRise(under - y, dirY, bend) : stormFall(y - shape.z - ANVIL_RIM_TOP, dirY, bend);
    // The box round its oval (anvilOval).
    float edge = 0.5 * mix(ANVIL_RIM, SUPER_ANVIL_RIM, turn.x), back = (1.4 + 1.1 * turn.x) * u_storms[at + 4].z;
    float halfLength = 0.5 * (wind.z + back);
    float along = abs(dot(q, wind.xy) + back - halfLength) - halfLength * (1.0 + edge / (0.35 * wind.w));
    float aside = abs(dot(q, vec2(-wind.y, wind.x))) - 0.575 * wind.w - edge;
    return max(level, max(max(along, aside), length(q) - u_storms[at + 3].w) / rate);
}

// Blocks along a ray (cloudClear's) that are certainly clear of every storm; 0 where there may be some. It is asked at every
// step, so it takes a storm by its parts: most of the air in one's reach is empty.
float stormClear(vec3 p, vec3 dir, float bend) {
    float across = max(length(dir.xz), 1e-5), clear = 1e5;
    vec2 lean = cloudLeanAt(p.y);
    for (int i = 0; i < u_stormCount && clear > 0.0; i++) {
        int at = i * STORM_VECTORS;
        // Where the wind has carried it at this height, and by how much that may still change.
        vec2 q = p.xz - lean - u_storms[at].xy - u_storms[at + 1].xy * (p.y - u_storms[at].z);
        // The steepest it gets before it is there: it cannot take longer than over level ground.
        float steep = abs(dir.y) + 2.0 * bend * clamp(length(q) / across, 0.0, 5e3);
        float rate = across + 0.6 * steep;
        clear = min(clear, min(towersClear(at, q, p.y, dir.y, bend, rate), anvilClear(at, q, p.y, dir.y, bend, rate)));
    }
    return max(clear, 0.0);
}
