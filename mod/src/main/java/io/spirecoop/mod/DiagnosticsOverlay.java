package io.spirecoop.mod;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.BitmapFont;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.megacrit.cardcrawl.core.Settings;
import com.megacrit.cardcrawl.helpers.FontHelper;

/** A passive overlay: no click capture, no gameplay state changes. */
final class DiagnosticsOverlay {
    private Texture background;
    private static final Color PANEL = new Color(0.035f, 0.045f, 0.065f, 0.94f);
    private static final Color TITLE = new Color(1.0f, 0.80f, 0.35f, 1.0f);
    private static final Color TEXT = new Color(0.92f, 0.94f, 0.97f, 1.0f);

    void render(SpriteBatch batch, String status) {
        BitmapFont font = FontHelper.tipBodyFont;
        if (font == null) {
            return;
        }
        ensureBackground();
        float scale = Settings.scale;
        float left = 28.0f * scale;
        float top = Settings.HEIGHT - 38.0f * scale;
        float width = Math.min(820.0f * scale, Settings.WIDTH - 56.0f * scale);
        float height = 228.0f * scale;
        Color priorBatchColor = new Color(batch.getColor());
        Color priorFontColor = new Color(font.getColor());
        try {
            batch.setColor(PANEL);
            batch.draw(background, left, top - height, width, height);
            batch.setColor(Color.WHITE);
            String[] lines = {
                localize(font, "尖塔联机 — 开发诊断", "Spire Coop - development diagnostics"),
                localize(font, "多人战斗尚未实现；本版本仅读取状态。",
                        "Multiplayer combat NOT implemented. Read-only diagnostics."),
                "F8: " + localize(font, "显示 / 隐藏面板", "toggle panel")
                        + "     F9: " + localize(font, "保存 JSON 快照", "save JSON snapshot"),
                localize(font, "开发目标：仅支持原版内容。", "Development target: vanilla content only."),
                localize(font, "其他模组不会被禁用；兼容性尚未验证。",
                        "Other mods are not disabled; compatibility is not verified."),
                localize(font, "写入状态：", "Snapshot: ") + status
            };
            float y = top - 18.0f * scale;
            for (int index = 0; index < lines.length; index++) {
                FontHelper.renderFontLeftTopAligned(batch, font, lines[index],
                        left + 18.0f * scale, y, index < 2 ? TITLE : TEXT);
                y -= 33.0f * scale;
            }
        } finally {
            font.setColor(priorFontColor);
            batch.setColor(priorBatchColor);
        }
    }

    private void ensureBackground() {
        if (background != null) {
            return;
        }
        Pixmap pixel = new Pixmap(1, 1, Pixmap.Format.RGBA8888);
        try {
            pixel.setColor(Color.WHITE);
            pixel.fill();
            background = new Texture(pixel);
        } finally {
            pixel.dispose();
        }
    }

    private static String localize(BitmapFont font, String chinese, String english) {
        for (int index = 0; index < chinese.length(); index++) {
            char character = chinese.charAt(index);
            if (character > 127 && !font.getData().hasGlyph(character)) {
                return english;
            }
        }
        return chinese;
    }
}
