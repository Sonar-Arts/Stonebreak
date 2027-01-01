using System.Runtime.InteropServices;

// The engine functions the C++ host hands over. The same order as `api` in main.cpp.
[StructLayout(LayoutKind.Sequential)]
public unsafe struct EngineApi
{
    public delegate* unmanaged<int, float, float, float, void*> NoiseSimplexFbm;
    public delegate* unmanaged<void*, void> NoiseDestroy;
    public delegate* unmanaged<void*, float*, float, float, int, int, float, float, int, int> Grid2d;
    public delegate* unmanaged<void*, long, long, long, int> Block;
    public delegate* unmanaged<void*, int, uint, double, double, double, float, ulong> Spawn;
    public delegate* unmanaged<byte*, void*> FormatRead;
    public delegate* unmanaged<byte*> FormatError;
}
