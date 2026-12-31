using System;
using System.IO;
using System.Reflection;
using System.Runtime.CompilerServices;
using System.Runtime.InteropServices;
using System.Runtime.Loader;
using System.Text;

namespace Bridge;

// Stays loaded; loads and unloads the content assembly. No exception leaves it: -1 and LastError.
public static unsafe class Entry
{
    static AssemblyLoadContext? context;
    static WeakReference? old;
    static delegate* managed<float*, float*, int, int> tick;
    static delegate* managed<int, int> fails;
    static delegate* managed<void*, void*, void*, ulong> engine;
    [ThreadStatic] static byte[]? error;

    static int Fail(Exception e)
    {
        error = Encoding.UTF8.GetBytes(e.GetType().Name + ": " + e.Message);
        return -1;
    }

    [UnmanagedCallersOnly]
    public static int LastError(byte* to, int capacity)
    {
        var e = error ?? [];
        int n = Math.Min(e.Length, capacity - 1);
        e.AsSpan(0, n).CopyTo(new Span<byte>(to, capacity));
        to[n] = 0;
        return n;
    }

    [UnmanagedCallersOnly]
    public static int Load(byte* path)
    {
        try { return LoadContent(Marshal.PtrToStringUTF8((nint)path)!); } catch (Exception e) { return Fail(e); }
    }

    [MethodImpl(MethodImplOptions.NoInlining)]
    static int LoadContent(string path)
    {
        context = new AssemblyLoadContext("content", isCollectible: true);
        using var bytes = new MemoryStream(File.ReadAllBytes(path)); // from memory: Windows would lock the file
        var rules = context.LoadFromStream(bytes).GetType("Content.Rules")!;
        tick = (delegate* managed<float*, float*, int, int>)Pointer(rules, "Tick");
        fails = (delegate* managed<int, int>)Pointer(rules, "Fails");
        engine = (delegate* managed<void*, void*, void*, ulong>)Pointer(rules, "UseEngine");
        return (int)rules.GetMethod("Version")!.Invoke(null, null)!;
    }

    static nint Pointer(Type rules, string method) => rules.GetMethod(method)!.MethodHandle.GetFunctionPointer();

    // 1 = the old version is really gone.
    [UnmanagedCallersOnly]
    public static int Unload()
    {
        try
        {
            Drop();
            for (int i = 0; i < 20 && old!.IsAlive; i++) { GC.Collect(); GC.WaitForPendingFinalizers(); }
            return old!.IsAlive ? 0 : 1;
        }
        catch (Exception e) { return Fail(e); }
    }

    [MethodImpl(MethodImplOptions.NoInlining)]
    static void Drop()
    {
        tick = null; fails = null; engine = null;
        old = new WeakReference(context);
        context!.Unload();
        context = null;
    }

    [UnmanagedCallersOnly]
    public static int Tick(float* positions, float* intents, int count)
    {
        try { return tick(positions, intents, count); } catch (Exception e) { return Fail(e); }
    }

    [UnmanagedCallersOnly]
    public static int Fails(int how)
    {
        try { return fails(how); } catch (Exception e) { return Fail(e); }
    }

    // 0 = it threw.
    [UnmanagedCallersOnly]
    public static ulong UseEngine(void* api, void* world, void* entities)
    {
        try { return engine(api, world, entities); } catch (Exception e) { Fail(e); return 0; }
    }

    [UnmanagedCallersOnly] public static long Allocated() => GC.GetAllocatedBytesForCurrentThread();

    [UnmanagedCallersOnly]
    public static int CallBack(delegate* unmanaged<int, int> f, int n)
    {
        int sum = 0;
        for (int i = 0; i < n; i++) sum += f(i) & 1;
        return sum;
    }
}
