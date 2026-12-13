package de.candycraft.netherevent;

import org.bukkit.util.Vector;

/** Kameraposition + Blickpunkt + Wackel-Staerke (0..1). */
record Pose(Vector pos, Vector look, double shake) {}
