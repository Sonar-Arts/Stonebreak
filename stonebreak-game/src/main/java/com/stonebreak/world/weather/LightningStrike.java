package com.stonebreak.world.weather;

/**
 * One lightning strike ({@code sbw_lightning_strike}); every client works out the same ones.
 *
 * @param seconds weather time it lands
 * @param x       world column
 * @param z       world column
 * @param seed    for the bolt's shape and sound
 */
public record LightningStrike(double seconds, double x, double z, long seed) {}
