package dev.inkboard.weather.warnings;

/**
 * What kind of DWD message a warning is. The level (1-4) comes from the CAP severity; the kind only changes the
 * label and the frame style of the widget.
 */
public enum WarningKind {
    /** An ordinary weather warning (Wetterwarnung, markante Wetterwarnung, Unwetter, extremes Unwetter). */
    WARNING,
    /** "Vorabinformation Unwetter": severe weather is likely but not yet warned (dashed frame). */
    PRELIMINARY,
    /** Heat warning ("starke/extreme Hitze"). */
    HEAT,
    /** UV warning. */
    UV
}
