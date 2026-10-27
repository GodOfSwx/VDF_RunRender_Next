package dev.vdfrunrender.client;

/** Right-docked sidebar: compact controls above the searchable effect list. */
public record VdfPlaybackPanelLayout(int x, int y, int width, int height, int controlsWidth,
                                     int listX, int listWidth) {
    public static VdfPlaybackPanelLayout fit(int screenWidth, int screenHeight) {
        int width = Math.min(224, Math.max(0, screenWidth / 2 - 16));
        int height = Math.min(480, Math.max(0, screenHeight - 16));
        int x = screenWidth - width - 8, y = 8;
        int inner = Math.max(0, width - 16);
        return new VdfPlaybackPanelLayout(x, y, width, height, inner, x + 8, inner);
    }
    public int controlsX() { return x + 8; }
    public boolean dense() { return height < 280; }
    public int axisTop() { return y + (dense() ? 42 : 48); }
    public int axisStride() { return dense() ? 18 : 22; }
    public int axisHeight() { return dense() ? 14 : 16; }
    public int rangeY() { return axisTop() + 2 * axisStride() + axisHeight() + 3; }
    public int actionsY() { return rangeY() + 13; }
    public int secondActionsY() { return actionsY() + 20; }
    public int attachmentY() { return secondActionsY() + 20; }
    public int handY() { return attachmentY() + 20; }
    public int aeroY() { return handY() + 20; }
    public int listHeadingY() { return aeroY() + 24; }
    public int searchY() { return listHeadingY() + 13; }
    public int listTop() { return searchY() + 22; }
    public int rows() { return Math.max(1, (y + height - 8 - listTop()) / 18); }
}
