package com.stonebreak.frozen;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import com.stonebreak.world.chunk.Cube;
import com.stonebreak.world.World;

/** The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit. */
public class FrozenAnimalGenerator {
    
    /** {@code world.getEntitySpawner()}. */
    public static FrozenEntitySpawner spawner;

    private static final List<FrozenAnimal> registeredAnimals = new ArrayList<>();
    
    static {
        // Register all available animal types
        registerAnimal(new FrozenCowAnimal());
        registerAnimal(new FrozenChickenAnimal());
        registerAnimal(new FrozenSheepAnimal());
        registerAnimal(new FrozenGooseAnimal());
        // Future animals can be added here:
        // registerAnimal(new PigAnimal());
    }
    
    /**
     * Registers a new animal type with the generator.
     * 
     * @param animal The animal implementation to register
     */
    public static void registerAnimal(FrozenAnimal animal) {
        registeredAnimals.add(animal);
    }
    
    /**
     * Spawns animals in the given chunk based on registered animal types.
     *
     * @param world The world instance
     * @param chunk The chunk to spawn animals in
     * @param random Random number generator
     * @param randomLock Synchronization lock for random access
     */
    public static void spawnAnimals(World world, Cube chunk, Random random, Object randomLock) {
        for (FrozenAnimal animal : registeredAnimals) {
            if (animal.canSpawnInChunk(chunk)) {
                double spawnChance;
                synchronized (randomLock) {
                    spawnChance = random.nextDouble();
                }

                if (spawnChance < animal.getSpawnProbability()) {
                    animal.spawn(world, chunk, random, randomLock);
                }
            }
        }
    }
}