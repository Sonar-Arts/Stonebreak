package com.stonebreak.world.generation.terrain.animals;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import com.stonebreak.world.chunk.Cube;
import com.stonebreak.world.World;
import com.stonebreak.world.generation.terrain.animals.animalRegistry.ChickenAnimal;
import com.stonebreak.world.generation.terrain.animals.animalRegistry.CowAnimal;
import com.stonebreak.world.generation.terrain.animals.animalRegistry.GooseAnimal;
import com.stonebreak.world.generation.terrain.animals.animalRegistry.SheepAnimal;

/**
 * Handles spawning of animals in the world during chunk generation.
 * Uses a registry system to manage different animal types.
 */
public class AnimalGenerator {
    
    private static final List<Animal> registeredAnimals = new ArrayList<>();
    
    static {
        // Register all available animal types
        registerAnimal(new CowAnimal());
        registerAnimal(new ChickenAnimal());
        registerAnimal(new SheepAnimal());
        registerAnimal(new GooseAnimal());
        // Future animals can be added here:
        // registerAnimal(new PigAnimal());
    }
    
    /**
     * Registers a new animal type with the generator.
     * 
     * @param animal The animal implementation to register
     */
    public static void registerAnimal(Animal animal) {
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
        for (Animal animal : registeredAnimals) {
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