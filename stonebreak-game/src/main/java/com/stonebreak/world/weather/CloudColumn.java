package com.stonebreak.world.weather;

/**
 * The low cloud over a world column ({@code sbw_cloud_column}), as rain, lightning and sound see it: the cloud at its
 * base, with the part inside the ground cut off.
 *
 * @param cover         0 = clear .. 1 = overcast
 * @param baseY         altitude of its underside, blocks
 * @param topY          altitude of its top
 * @param precipitation rain or snow falling from it, 0..1
 * @param storm         0..1: how far it is a thundercloud
 */
public record CloudColumn(float cover, float baseY, float topY, float precipitation, float storm) {

    public static final CloudColumn CLEAR = new CloudColumn(0f, 0f, 0f, 0f, 0f);

    public boolean isClear() {
        return cover <= 0f;
    }
}
