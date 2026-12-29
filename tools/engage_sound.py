"""The sound of a connected controller (Cue.ENGAGE), in the three sets. Its beats are the ones of EngageTime.

python tools/engage_sound.py <sounds.py> <where to>
sounds.py has the instruments of all the app's sounds; the owner keeps it. Needs numpy, scipy and soundfile."""
import importlib.util
import sys

import numpy as np
import soundfile as sf

spec = importlib.util.spec_from_file_location("family", sys.argv[1])
F = importlib.util.module_from_spec(spec)
spec.loader.exec_module(F)
hz, W, G, X = F.hz, F.wood, F.glass, F.pix
SPEED = 0.8
HIT, OUT, LAND, HOME = (t / SPEED for t in (0.24, 0.34, 0.68, 1.62))


def noise(low, high, fall, times=8):
    t = F.T(fall * times)
    return F.filt(F.rng.standard_normal(len(t)), "bandpass", (low, high)) * np.exp(-t / fall)


def wood():
    return F.room(F.mix(
        2.6,
        # the halves, one from each side
        (.09, W(hz("D4"), .05, .7), .30, -1), (.20, W(hz("A4"), .05, .7), .36, 1),
        (HIT, W(hz("D3"), .24, 1.2), 1.0), (HIT, W(hz("D4"), .2, 1.), 1.0), (HIT, W(hz("A4"), .13, .9), .6),
        (HIT, F.sine(620, .075, .001, 147, .022), 1.1), (HIT, noise(350, 2400, .007), .85),
        # the name
        (LAND - .06, F.pad([hz("D4"), hz("A4"), hz("F#5")], 1.3, .10, .42), .5),
        (LAND, W(hz("A4"), .30, .6), .42, -.2), (LAND, W(hz("F#5"), .34, .7), .5, .2),
        (HOME, W(hz("D6"), .09, .7), .32, .1)), .34, 1.2)


def glass():
    return F.room(F.mix(
        2.6,
        (0, F.swell(HIT + .01, 320, 5200, .93), .34, -.95), (0, F.swell(HIT + .01, 320, 5200, .93), .34, .95),
        (HIT, F.sine(560, .17, .001, 82.4, .035), 1.0), (HIT, G(hz("E4"), .30, 2.4, 1.41, .002), .7, -.15), (HIT, G(hz("B4"), .24, 1.6, 2, .002), .55, .15),
        (HIT, noise(1800, 9000, .010), .30), (HIT, F.sine(hz("E3"), .3, .003), .6),
        (LAND - .06, F.pad([hz("E4"), hz("B4"), hz("G#5")], 1.4, .10, .5, bright=4200), .5),
        (LAND, G(hz("B4"), .5, .8, 2, .008), .42, -.2), (LAND, G(hz("G#5"), .55, .7, 2, .010), .45, .2),
        (HOME, G(hz("E6"), .10, .5, 2, .004), .28, .1)), .40, 1.5, 9500)


def pixel():
    return F.room(F.mix(
        2.6,
        (.09, X(hz("C4"), .026, .5, .010), .36, -.9), (.20, X(hz("G4"), .026, .5, .010), .42, .9),
        (HIT, X(hz("C4"), .10, .5, .05, -14), 1.0), (HIT, X(hz("C3"), .12, .5, .08, -5), .9), (HIT, noise(400, 5200, .03, 5), .5),
        (LAND, X(hz("G5"), .16, .25, .12, 0, .004), .42, -.2), (LAND, X(hz("E5"), .16, .5, .12), .34, .2),
        (HOME, X(hz("C6"), .04, .5, .02), .32)), .24, .8)


for name, make in (("wood", wood), ("glass", glass), ("pixel", pixel)):
    y = F.master(make(), -13.5)   # as loud as the start of a game
    sf.write(f"{sys.argv[2]}/allulator_sound_{name}_engage.ogg", y.T.astype("float32"), F.SR, format="OGG", subtype="VORBIS")

    def loud(at, long=.09):
        return 20 * np.log10(np.sqrt((y[:, int(at * F.SR):int((at + long) * F.SR)] ** 2).mean()) + 1e-9)
    print(f"{name:6}{y.shape[1] / F.SR:.2f} s  level {F.level(y):.1f}  peak {20 * np.log10(np.abs(y).max()):.1f}  hit {loud(HIT):.1f}  name {loud(LAND):.1f}  home {loud(HOME):.1f}")
