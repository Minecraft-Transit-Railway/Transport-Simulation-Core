package org.mtr.core.data;

/** Settings of one directed signal. Moving block permits sharing on routes starting here. */
public record PathSignalConfiguration(boolean enableMovingBlock) {
	public static final PathSignalConfiguration MOVING_BLOCK = new PathSignalConfiguration(true);
	public static final PathSignalConfiguration EXCLUSIVE = new PathSignalConfiguration(false);
}
