using System;

namespace Content;

// The part that is reloaded: what a mob script would be.
public static unsafe class Rules
{
#if VERSION_2
    public static int Version() => 2;
#else
    public static int Version() => 1;
#endif

    // One call a tick: reads a view of native positions, writes intents.
    public static int Tick(float* positions, float* intents, int count)
    {
        for (int i = 0; i < count; i++) intents[i] = -positions[i] * 0.5f;
        return count;
    }

    sealed class Goblin { public int Camp = 1; }
    static readonly Goblin?[] goblins = new Goblin?[1];

    public static int Fails(int how) => how switch
    {
        0 => throw new InvalidOperationException("goblin has no camp"),
        1 => goblins[0]!.Camp, // the processor's fault becomes an exception
        _ => 100 / (how - 2),
    };

    // The same questions as `ask` in main.cpp, so the answers must have the same hash. Allocates nothing.
    public static ulong UseEngine(EngineApi* api, void* world, void* entities)
    {
        ulong hash = 14695981039346656037;
        void* noise = api->NoiseSimplexFbm(4, 2.0f, 0.5f, 0.01f);
        float* grid = stackalloc float[32 * 32];
        if (api->Grid2d(noise, grid, -400, 250, 32, 32, 1, 1, 1337) != 0) return 0;
        api->NoiseDestroy(noise);
        for (int i = 0; i < 32 * 32; i++) hash = (hash ^ *(uint*)&grid[i]) * 1099511628211;
        for (long z = 0; z < 32; z++)
            for (long y = -8; y < 56; y++)
                for (long x = 0; x < 32; x++)
                    hash = (hash ^ (uint)api->Block(world, x, y, z)) * 1099511628211;
        if (api->Spawn(entities, 3, 0, 7, 0, 0, 0) == 0) return 0;
        // The engine throws and catches inside this call; C# must see only the answer.
        if (api->FormatRead(null) != null) return 0;
        for (byte* c = api->FormatError(); *c != 0; c++) hash = (hash ^ *c) * 1099511628211;
        return hash;
    }
}
