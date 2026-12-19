package app.htmlapp;

/** Line icons (24x24 grid, stroke 2) - the same set the web tool uses. */
final class Icons {
    private Icons() {}
    static String[] get(String name) {
        switch (name) {
            case "headphones": return new String[]{"M3 14h3a2 2 0 0 1 2 2v3a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-7a9 9 0 0 1 18 0v7a2 2 0 0 1-2 2h-1a2 2 0 0 1-2-2v-3a2 2 0 0 1 2-2h3"};
            case "play": return new String[]{"M6 3L20 12L6 21L6 3Z"};
            case "pause": return new String[]{"M15 4h2a1 1 0 0 1 1 1v14a1 1 0 0 1 -1 1h-2a1 1 0 0 1 -1 -1v-14a1 1 0 0 1 1 -1Z", "M7 4h2a1 1 0 0 1 1 1v14a1 1 0 0 1 -1 1h-2a1 1 0 0 1 -1 -1v-14a1 1 0 0 1 1 -1Z"};
            case "rotate-ccw": return new String[]{"M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8", "M3 3v5h5"};
            case "rotate-cw": return new String[]{"M21 12a9 9 0 1 1-9-9c2.52 0 4.93 1 6.74 2.74L21 8", "M21 3v5h-5"};
            case "book-open": return new String[]{"M12 7v14", "M3 18a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1h5a4 4 0 0 1 4 4 4 4 0 0 1 4-4h5a1 1 0 0 1 1 1v13a1 1 0 0 1-1 1h-6a3 3 0 0 0-3 3 3 3 0 0 0-3-3z"};
            case "search": return new String[]{"M11 11m-8 0a8 8 0 1 0 16 0a8 8 0 1 0 -16 0", "m21 21-4.3-4.3"};
            case "chevron-up": return new String[]{"m18 15-6-6-6 6"};
            case "chevron-down": return new String[]{"m6 9 6 6 6-6"};
            case "map-pin": return new String[]{"M20 10c0 4.993-5.539 10.193-7.399 11.799a1 1 0 0 1-1.202 0C9.539 20.193 4 14.993 4 10a8 8 0 0 1 16 0", "M12 10m-3 0a3 3 0 1 0 6 0a3 3 0 1 0 -6 0"};
            case "bookmark": return new String[]{"m19 21-7-4-7 4V5a2 2 0 0 1 2-2h10a2 2 0 0 1 2 2v16z"};
            case "trash": return new String[]{"M3 6h18", "M19 6v14c0 1-1 2-2 2H7c-1 0-2-1-2-2V6", "M8 6V4c0-1 1-2 2-2h4c1 0 2 1 2 2v2"};
            case "x": return new String[]{"M18 6 6 18", "m6 6 12 12"};
            case "arrow-left": return new String[]{"m12 19-7-7 7-7", "M19 12H5"};
            case "check": return new String[]{"M20 6 9 17l-5-5"};
            case "loader": return new String[]{"M21 12a9 9 0 1 1-6.219-8.56"};
            case "approx": return new String[]{"M4 9c2.5-2.5 5 2.5 8 0s5.500 2.500 8 0", "M4 16c2.500-2.500 5 2.500 8 0s5.500 2.500 8 0"};
            case "exact": return new String[]{"M5 9h14", "M5 15h14"};
            case "gauge": return new String[]{"m12 14 4-4", "M3.34 19a10 10 0 1 1 17.32 0"};
            case "moon": return new String[]{"M12 3a6 6 0 0 0 9 9 9 9 0 1 1-9-9Z"};
            case "sun": return new String[]{"M12 12m-4 0a4 4 0 1 0 8 0a4 4 0 1 0 -8 0", "M12 2v2", "M12 20v2", "m4.93 4.93 1.41 1.41", "m17.66 17.66 1.41 1.41", "M2 12h2", "M20 12h2", "m6.34 17.66-1.41 1.41", "m19.07 4.93-1.41 1.41"};
            case "settings": return new String[]{"M12.22 2h-.44a2 2 0 0 0-2 2v.18a2 2 0 0 1-1 1.73l-.43.25a2 2 0 0 1-2 0l-.15-.08a2 2 0 0 0-2.73.73l-.22.38a2 2 0 0 0 .73 2.73l.15.1a2 2 0 0 1 1 1.72v.51a2 2 0 0 1-1 1.74l-.15.09a2 2 0 0 0-.73 2.73l.22.38a2 2 0 0 0 2.73.73l.15-.08a2 2 0 0 1 2 0l.43.25a2 2 0 0 1 1 1.73V20a2 2 0 0 0 2 2h.44a2 2 0 0 0 2-2v-.18a2 2 0 0 1 1-1.73l.43-.25a2 2 0 0 1 2 0l.15.08a2 2 0 0 0 2.73-.73l.22-.39a2 2 0 0 0-.73-2.73l-.15-.08a2 2 0 0 1-1-1.74v-.5a2 2 0 0 1 1-1.74l.15-.09a2 2 0 0 0 .73-2.73l-.22-.38a2 2 0 0 0-2.73-.73l-.15.08a2 2 0 0 1-2 0l-.43-.25a2 2 0 0 1-1-1.73V4a2 2 0 0 0-2-2z", "M12 12m-3 0a3 3 0 1 0 6 0a3 3 0 1 0 -6 0"};
            case "folder-open": return new String[]{"m6 14 1.5-2.9A2 2 0 0 1 9.24 10H20a2 2 0 0 1 1.94 2.5l-1.54 6a2 2 0 0 1-1.95 1.5H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h3.9a2 2 0 0 1 1.69.9l.81 1.2a2 2 0 0 0 1.67.9H18a2 2 0 0 1 2 2v2"};
            case "download": return new String[]{"M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4", "m7 10 5 5 5-5", "M12 15V3"};
            case "wrench": return new String[]{"M14.7 6.3a1 1 0 0 0 0 1.4l1.6 1.6a1 1 0 0 0 1.4 0l3.77-3.77a6 6 0 0 1-7.94 7.94l-6.91 6.91a2.12 2.12 0 0 1-3-3l6.91-6.91a6 6 0 0 1 7.94-7.94l-3.76 3.76z"};
            case "check-circle": return new String[]{"M12 12m-10 0a10 10 0 1 0 20 0a10 10 0 1 0 -20 0", "m9 12 2 2 4-4"};
            case "x-circle": return new String[]{"M12 12m-10 0a10 10 0 1 0 20 0a10 10 0 1 0 -20 0", "m15 9-6 6", "m9 9 6 6"};
            case "info": return new String[]{"M12 12m-10 0a10 10 0 1 0 20 0a10 10 0 1 0 -20 0", "M12 16v-4", "M12 8h.01"};
            case "type": return new String[]{"M4 7V4h16v3", "M9 20h6", "M12 4v16"};
            case "maximize": return new String[]{"M8 3H5a2 2 0 0 0-2 2v3", "M21 8V5a2 2 0 0 0-2-2h-3", "M3 16v3a2 2 0 0 0 2 2h3", "M16 21h3a2 2 0 0 0 2-2v-3"};
            case "plus": return new String[]{"M5 12h14", "M12 5v14"};
            case "minus": return new String[]{"M5 12h14"};
            case "wind": return new String[]{"M12.8 19.6A2 2 0 1 0 14 16H2", "M17.5 8a2.5 2.5 0 1 1 2 4H2", "M9.8 4.4A2 2 0 1 1 11 8H2"};
            case "camera": return new String[]{"M14.5 4h-5L7 7H4a2 2 0 0 0-2 2v9a2 2 0 0 0 2 2h16a2 2 0 0 0 2-2V9a2 2 0 0 0-2-2h-3l-2.5-3z", "M12 13m-3 0a3 3 0 1 0 6 0a3 3 0 1 0 -6 0"};
            case "repeat": return new String[]{"m17 2 4 4-4 4", "M3 11v-1a4 4 0 0 1 4-4h14", "m7 22-4-4 4-4", "M21 13v1a4 4 0 0 1-4 4H3"};
            case "timer": return new String[]{"M10 2L14 2", "M12 14L15 11", "M12 14m-8 0a8 8 0 1 0 16 0a8 8 0 1 0 -16 0"};
            case "share-2": return new String[]{"M18 5m-3 0a3 3 0 1 0 6 0a3 3 0 1 0 -6 0", "M6 12m-3 0a3 3 0 1 0 6 0a3 3 0 1 0 -6 0", "M18 19m-3 0a3 3 0 1 0 6 0a3 3 0 1 0 -6 0", "M8.59 13.51L15.42 17.49", "M15.41 6.51L8.59 10.49"};
            case "copy": return new String[]{"M10 8h10a2 2 0 0 1 2 2v10a2 2 0 0 1 -2 2h-10a2 2 0 0 1 -2 -2v-10a2 2 0 0 1 2 -2Z", "M4 16c-1.1 0-2-.9-2-2V4c0-1.1.9-2 2-2h10c1.1 0 2 .9 2 2"};
            case "eye-off": return new String[]{"M10.733 5.076a10.744 10.744 0 0 1 11.205 6.575 1 1 0 0 1 0 .696 10.747 10.747 0 0 1-1.444 2.49", "M14.084 14.158a3 3 0 0 1-4.242-4.242", "M17.479 17.499a10.75 10.75 0 0 1-15.417-5.151 1 1 0 0 1 0-.696 10.75 10.75 0 0 1 4.446-5.143", "m2 2 20 20"};
            case "zap": return new String[]{"M4 14a1 1 0 0 1-.78-1.63l9.9-10.2a.5.5 0 0 1 .86.46l-1.92 6.02A1 1 0 0 0 13 10h7a1 1 0 0 1 .78 1.63l-9.9 10.2a.5.5 0 0 1-.86-.46l1.92-6.02A1 1 0 0 0 11 14z"};
            case "smartphone": return new String[]{"M7 2h10a2 2 0 0 1 2 2v16a2 2 0 0 1 -2 2h-10a2 2 0 0 1 -2 -2v-16a2 2 0 0 1 2 -2Z", "M12 18h.01"};
            case "skip-back": return new String[]{"M19 20L9 12L19 4L19 20Z", "M5 19L5 5"};
            case "skip-forward": return new String[]{"M5 4L15 12L5 20L5 4Z", "M19 5L19 19"};
            case "arrow-right": return new String[]{"M5 12h14", "m12 5 7 7-7 7"};
            case "arrow-up": return new String[]{"m5 12 7-7 7 7", "M12 19V5"};
            case "arrow-down": return new String[]{"M12 5v14", "m19 12-7 7-7-7"};
            case "move": return new String[]{"M5 9l-3 3 3 3", "M9 5l3-3 3 3", "M15 19l-3 3-3-3", "M19 9l3 3-3 3", "M2 12h20", "M12 2v20"};
            case "eye": return new String[]{"M2.062 12.348a1 1 0 0 1 0-.696 10.75 10.75 0 0 1 19.876 0 1 1 0 0 1 0 .696 10.75 10.75 0 0 1-19.876 0", "M12 12m-3 0a3 3 0 1 0 6 0a3 3 0 1 0 -6 0"};
            case "star": return new String[]{"M11.525 2.295a.53.53 0 0 1 .95 0l2.31 4.679a2.123 2.123 0 0 0 1.595 1.16l5.166.756a.53.53 0 0 1 .294.904l-3.736 3.638a2.123 2.123 0 0 0-.611 1.878l.882 5.14a.53.53 0 0 1-.771.56l-4.618-2.428a2.122 2.122 0 0 0-1.973 0L6.396 21.01a.53.53 0 0 1-.77-.56l.881-5.139a2.122 2.122 0 0 0-.611-1.879L2.16 9.795a.53.53 0 0 1 .294-.906l5.165-.755a2.122 2.122 0 0 0 1.597-1.16z"};
            case "pencil": return new String[]{"M21.174 6.812a1 1 0 0 0-3.986-3.987L3.842 16.174a2 2 0 0 0-.5.83l-1.321 4.352a.5.5 0 0 0 .623.622l4.353-1.32a2 2 0 0 0 .83-.497z", "m15 5 4 4"};
            case "pip": return new String[]{"M3 5h18v14H3z", "M12 12h7v5h-7z"};
            default: return new String[0];
        }
    }
}
