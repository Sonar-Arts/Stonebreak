/* The sunlight on a cloud by its height. A cloud stands kilometres up, so its horizon dips below the ground's: it keeps
 * the sun for a while after sunset, lit from below in deep red, the high cloud last. The game's clouds hang a few hundred
 * blocks up, too low for that to show, so for lighting alone each height counts as a true altitude: the slab spans 1500 to
 * 4000 m and the high clouds at up to 9000 m. There
 *  - the horizon dips by sqrt(2h/R), and the cloud is lit while the sun's disc is above it;
 *  - the beam crosses Kasten and Young's (1989) relative air mass and keeps exp(-tau * m) of each channel;
 *  - the colour is that against the overhead sun's, so noon light is white, dimmed by the red channel's cube root only
 *    (a 20 times dimmer beam reads 3 times darker, as the eye adapts). */
#pragma once

namespace stonebreak::weather {

/* Whether the sun still lights the highest cloud, for a sun whose direction has height `sunY`. */
bool sunLightsHighestCloud(float sunY);

/* `count` RGB colours from the slab's bottom to the top of the high clouds, times `strength`. `aerosol`: haze against a clear day's. */
void bakeSunlight(float sunY, float aerosol, float strength, int count, float* rgb);

} // namespace stonebreak::weather
