package io.spirecoop.mod;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input;
import com.badlogic.gdx.graphics.*;
import com.badlogic.gdx.graphics.g2d.*;
import com.badlogic.gdx.graphics.g2d.freetype.FreeTypeFontGenerator;
import com.badlogic.gdx.utils.ScreenUtils;
import com.google.gson.GsonBuilder;
import com.megacrit.cardcrawl.core.Settings;
import com.megacrit.cardcrawl.helpers.FontHelper;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Local developer arena. Native card actions and rendering, limited content, isolated profiles only. */
final class SandboxArena {
    private static boolean active;
    private Path root;
    private NetworkCombatSession session;
    private Texture pixel;
    private BitmapFont font;
    private boolean ownsFont, initialCapture, done, oldFast;
    private Throwable failure;
    private int frames, finalFrames;
    static boolean isActive() { return active; }

    void tick() {
        String mode = System.getProperty("spirecoop.sandbox");
        if (mode == null || done) { return; }
        try {
            if (++frames == 1) {
                root = IsolatedRuntime.require(); oldFast = Settings.FAST_MODE;
                Settings.FAST_MODE = Boolean.parseBoolean(System.getProperty("spirecoop.fastMode", "false"));
            }
            if (frames < 30) { return; }
            if (session == null) { session = new NetworkCombatSession(); active = true; }
            session.tick();
            if ("auto".equals(mode)) {
                if (frames > 12000) { throw new IllegalStateException("Sandbox frame budget exceeded"); }
                session.automaticInput();
            } else { input(); }
        } catch (Throwable error) { error.printStackTrace(); failure = error; }
    }

    private void input() {
        if (!session.canAct() && !session.choosing()) { return; }
        List<String> cards = session.game.handIds(session.owner);
        int[] keys = {Input.Keys.NUM_1,Input.Keys.NUM_2,Input.Keys.NUM_3,Input.Keys.NUM_4,Input.Keys.NUM_5,
                Input.Keys.NUM_6,Input.Keys.NUM_7,Input.Keys.NUM_8,Input.Keys.NUM_9,Input.Keys.NUM_0};
        for (int i=0; i<cards.size() && i<keys.length; i++) {
            if (Gdx.input.isKeyJustPressed(keys[i])) { session.play(cards.get(i)); return; }
        }
        if (Gdx.input.isKeyJustPressed(Input.Keys.E)) { session.endTurn(); }
        if (Gdx.input.justTouched()) {
            float x = Gdx.input.getX() / (float)Gdx.graphics.getWidth();
            float y = 1 - Gdx.input.getY() / (float)Gdx.graphics.getHeight();
            if (x > 0.83f && y > 0.34f && y < 0.42f) { session.endTurn(); return; }
            if (y > 0.05f && y < 0.33f) {
                for (int i=0; i<cards.size(); i++) {
                    if (Math.abs(x - (0.5f + (i - (cards.size()-1)/2.0f)*0.13f)) < 0.06f) { session.play(cards.get(i)); return; }
                }
            }
        }
    }

    void render(SpriteBatch batch) {
        if (root == null || done || (session == null && failure == null)) { return; }
        try {
            ensureGraphics();
            float w=Settings.WIDTH, h=Settings.HEIGHT;
            batch.setColor(new Color(0.025f,0.035f,0.06f,1)); batch.draw(pixel,0,0,w,h);
            batch.setColor(new Color(0.07f,0.10f,0.16f,1)); batch.draw(pixel,w*0.04f,h*0.44f,w*0.92f,h*0.39f);
            batch.setColor(Color.WHITE);
            text(batch,"尖塔合作 · 战斗测试",w*0.05f,h*0.94f,new Color(0.95f,0.78f,0.4f,1));
            text(batch,"仅限已验证卡牌 · 暂无地图、奖励及存档",w*0.05f,h*0.89f,Color.LIGHT_GRAY);
            if (session != null) {
                session.game.renderBattle(batch,session.owner);
                text(batch,"A 铁甲战士   HP " + session.game.health("A") + "   能量 " + session.game.energy("A")
                        + "   格挡 " + session.game.block("A"),w*0.07f,h*0.79f,Color.WHITE);
                text(batch,"B 静默猎手   HP " + session.game.health("B") + "   能量 " + session.game.energy("B")
                        + "   格挡 " + session.game.block("B"),w*0.07f,h*0.74f,Color.WHITE);
                text(batch,"史莱姆   HP " + session.game.enemyHealth() + "   易伤 " + session.game.vulnerable(),w*0.65f,h*0.79f,Color.WHITE);
                text(batch,"第 " + session.game.round() + " 回合   当前玩家 " + session.owner + "   " + session.state(),w*0.05f,h*0.40f,new Color(0.55f,0.85f,1,1));
                batch.setColor(session.canAct() ? new Color(0.20f,0.38f,0.28f,1) : new Color(0.12f,0.15f,0.18f,1));
                batch.draw(pixel,w*0.83f,h*0.34f,w*0.13f,h*0.08f); batch.setColor(Color.WHITE);
                text(batch,"结束回合 [E]",w*0.84f,h*0.39f,Color.WHITE);
                text(batch,"点击手牌或按数字键出牌；需要弃牌时同样选择手牌。",w*0.05f,h*0.045f,Color.LIGHT_GRAY);
                text(batch,"已同步动作 " + session.committed(),w*0.79f,h*0.94f,Color.LIGHT_GRAY);
            }
            if (failure != null) { text(batch,"连接或结算失败，请关闭测试窗口。",w*0.05f,h*0.34f,Color.SALMON); }
            if (!initialCapture) { capture(batch,"arena-initial.png"); initialCapture=true; }
            if (failure != null || (session != null && session.finished() && ++finalFrames >= 20)) {
                capture(batch,"arena-final.png"); finish();
            }
        } catch (Throwable error) { error.printStackTrace(); failure=error; finish(); }
        finally { batch.setColor(Color.WHITE); }
    }

    private void ensureGraphics() {
        if (pixel == null) {
            Pixmap map = new Pixmap(1,1,Pixmap.Format.RGBA8888);
            map.setColor(Color.WHITE);map.fill();pixel=new Texture(map);map.dispose();
            Path chineseFont=Paths.get(System.getenv("WINDIR"),"Fonts","msyh.ttc");
            if (Files.exists(chineseFont)) {
                FreeTypeFontGenerator generator=new FreeTypeFontGenerator(Gdx.files.absolute(chineseFont.toString()));
                try {
                    FreeTypeFontGenerator.FreeTypeFontParameter params=new FreeTypeFontGenerator.FreeTypeFontParameter();
                    params.size=Math.max(16,Math.round(24*Settings.scale));
                    params.characters=FreeTypeFontGenerator.DEFAULT_CHARS+"尖塔合作战斗测试仅限已验证卡牌暂无地图奖励及存档铁甲战士静默猎手能量格挡史莱姆易伤第回当前玩家结束点击或按数字键出需要弃时同样选择同步动作等待队友连接胜利正在与算失败请关闭窗口一张置，。：；·";
                    font=generator.generateFont(params);ownsFont=true;
                } finally { generator.dispose(); }
            } else { font=FontHelper.tipBodyFont; }
        }
    }
    private void text(SpriteBatch batch,String value,float x,float y,Color color) {
        FontHelper.renderFontLeftTopAligned(batch,font,value,x,y,color);
    }
    private void capture(SpriteBatch batch,String name) throws Exception {
        batch.end();
        Pixmap image=null;
        try {
            int width=Gdx.graphics.getWidth(), height=Gdx.graphics.getHeight();
            image=new Pixmap(width,height,Pixmap.Format.RGBA8888);
            image.getPixels().put(ScreenUtils.getFrameBufferPixels(0,0,width,height,true));
            image.getPixels().position(0);
            PixmapIO.writePNG(Gdx.files.absolute(root.resolve(name).toString()),image);
        } finally { if(image!=null){image.dispose();} batch.begin(); }
    }
    private void finish() {
        if (done || root==null) { return; } done=true;
        Map<String,Object> result=new LinkedHashMap<String,Object>();
        boolean passed=failure==null && session!=null && session.finished() && session.game.won();
        result.put("runId",System.getProperty("spirecoop.runId"));
        result.put("artifactSha256",System.getProperty("spirecoop.artifactHash"));
        result.put("runtimeSha256",System.getProperty("spirecoop.runtimeHash"));
        result.put("scope","interactive-vanilla-sandbox");result.put("status",passed?"passed":"failed");
        result.put("gameFrames",frames);result.put("networkedCombat",true);
        result.put("networkPlayer",System.getProperty("spirecoop.networkPlayer"));
        result.put("networkSession",System.getProperty("spirecoop.networkSession"));
        result.put("checks",Arrays.asList("native card actions, shared turns, synchronized completion", "native character/card rendering"));
        result.put("committedSequence",session==null?0:session.committed());
        result.put("completedHashes",session==null?Collections.emptyList():session.hashes);
        result.put("enemyHealth",session==null?-1:session.game.enemyHealth());
        result.put("battleWon",passed);
        if(failure!=null){result.put("failure",failure.toString());}
        if(session!=null){session.close();}
        if(ownsFont && font!=null){font.dispose();}
        if(pixel!=null){pixel.dispose();}
        Settings.FAST_MODE=oldFast;
        try {
            Path temporary=root.resolve("result.tmp");
            Files.write(temporary,new GsonBuilder().setPrettyPrinting().create().toJson(result).getBytes(StandardCharsets.UTF_8));
            Files.move(temporary,root.resolve("result-"+System.getProperty("spirecoop.runId")+".json"),StandardCopyOption.ATOMIC_MOVE);
        } catch(Exception error){error.printStackTrace();}
    }
}
