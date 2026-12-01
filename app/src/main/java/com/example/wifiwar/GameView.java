package com.example.wifiwar;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

public class GameView extends SurfaceView implements SurfaceHolder.Callback, Runnable, NetManager.Listener {

    static final float WORLD = 3000f;
    static final float VIEW_H = 900f;
    static final float PLAYER_R = 22f;
    static final float SPEED = 280f;
    static final float BULLET_SPEED = 950f;
    static final float BULLET_LIFE = 1.1f;
    static final int DAMAGE = 20;
    static final long FIRE_DELAY = 220;
    static final int[] COLORS = {0xFFE53935, 0xFF1E88E5, 0xFF43A047, 0xFFFB8C00,
            0xFF8E24AA, 0xFF00ACC1, 0xFFFDD835, 0xFFD81B60};

    static class Remote {
        String id, name;
        float x, y, tx, ty, angle;
        int hp, kills, color;
        long seen;
    }

    static class Bullet {
        String owner;
        float x, y, dx, dy, life;
    }

    static class Feed {
        String text;
        long t;
    }

    static class Score {
        String name;
        int kills, color;
        boolean me;
    }

    private final Object lock = new Object();
    private final Map<String, Remote> remotes = new HashMap<String, Remote>();
    private final List<Bullet> bullets = new ArrayList<Bullet>();
    private final List<RectF> walls = new ArrayList<RectF>();
    private final List<Feed> feed = new ArrayList<Feed>();

    private final String myId = UUID.randomUUID().toString().substring(0, 8);
    private final String myName;
    private final int myColor;
    private float px, py, pangle;
    private int hp = 100, kills = 0, deaths = 0;
    private boolean dead = false;
    private long respawnAt, lastShot, lastSend;

    private NetManager net;
    private boolean netOk = true;
    private Thread thread;
    private volatile boolean running;
    private final float density;

    // touch
    private volatile int movePtr = -1, aimPtr = -1;
    private float moveCx, moveCy, moveX, moveY, aimCx, aimCy, aimX, aimY;
    private final float jr;

    // paints
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);

    public GameView(Context ctx, String name) {
        super(ctx);
        myName = name;
        myColor = new Random().nextInt(COLORS.length);
        density = ctx.getResources().getDisplayMetrics().density;
        jr = 60f * density;
        stroke.setStyle(Paint.Style.STROKE);
        fill.setStyle(Paint.Style.FILL);
        buildWalls();
        respawn();
        getHolder().addCallback(this);
        setFocusable(true);
    }

    // ---------- world ----------
    private void buildWalls() {
        Random r = new Random(777);
        for (int i = 0; i < 45; i++) {
            float w = 80 + r.nextFloat() * 180;
            float h = 80 + r.nextFloat() * 180;
            float x = r.nextFloat() * (WORLD - w);
            float y = r.nextFloat() * (WORLD - h);
            walls.add(new RectF(x, y, x + w, y + h));
        }
    }

    private boolean hitsWall(float x, float y) {
        for (RectF w : walls) {
            float cx = Math.max(w.left, Math.min(x, w.right));
            float cy = Math.max(w.top, Math.min(y, w.bottom));
            float dx = x - cx, dy = y - cy;
            if (dx * dx + dy * dy < PLAYER_R * PLAYER_R) return true;
        }
        return false;
    }

    private void respawn() {
        Random r = new Random();
        for (int i = 0; i < 200; i++) {
            float x = 100 + r.nextFloat() * (WORLD - 200);
            float y = 100 + r.nextFloat() * (WORLD - 200);
            if (!hitsWall(x, y) && !hitsWall(x + 40, y) && !hitsWall(x - 40, y)
                    && !hitsWall(x, y + 40) && !hitsWall(x, y - 40)) {
                px = x;
                py = y;
                break;
            }
        }
        hp = 100;
        dead = false;
    }

    private void moveWithCollision(float dx, float dy) {
        float nx = Math.max(PLAYER_R, Math.min(WORLD - PLAYER_R, px + dx));
        if (!hitsWall(nx, py)) px = nx;
        float ny = Math.max(PLAYER_R, Math.min(WORLD - PLAYER_R, py + dy));
        if (!hitsWall(px, ny)) py = ny;
    }

    private String nameOf(String id) {
        if (id.equals(myId)) return myName;
        Remote r = remotes.get(id);
        return r != null ? r.name : "؟";
    }

    private void addFeed(String s) {
        Feed f = new Feed();
        f.text = s;
        f.t = System.currentTimeMillis();
        feed.add(f);
        while (feed.size() > 5) feed.remove(0);
    }

    // ---------- network ----------
    @Override
    public void onPacket(String[] p) {
        try {
            String type = p[1];
            long now = System.currentTimeMillis();
            if (type.equals("S")) {
                String id = p[2];
                if (id.equals(myId)) return;
                synchronized (lock) {
                    Remote r = remotes.get(id);
                    if (r == null) {
                        r = new Remote();
                        r.id = id;
                        r.x = Float.parseFloat(p[4]);
                        r.y = Float.parseFloat(p[5]);
                        remotes.put(id, r);
                    }
                    r.name = p[3];
                    r.tx = Float.parseFloat(p[4]);
                    r.ty = Float.parseFloat(p[5]);
                    r.angle = Float.parseFloat(p[6]);
                    r.hp = Integer.parseInt(p[7]);
                    r.kills = Integer.parseInt(p[8]);
                    r.color = Math.abs(Integer.parseInt(p[9])) % COLORS.length;
                    r.seen = now;
                }
            } else if (type.equals("B")) {
                String owner = p[2];
                if (owner.equals(myId)) return;
                Bullet b = new Bullet();
                b.owner = owner;
                b.x = Float.parseFloat(p[3]);
                b.y = Float.parseFloat(p[4]);
                b.dx = Float.parseFloat(p[5]);
                b.dy = Float.parseFloat(p[6]);
                b.life = BULLET_LIFE;
                synchronized (lock) {
                    bullets.add(b);
                }
            } else if (type.equals("K")) {
                String killer = p[2], victim = p[3];
                if (victim.equals(myId)) return;
                synchronized (lock) {
                    if (killer.equals(myId)) kills++;
                    addFeed(nameOf(killer) + "  ->  " + nameOf(victim));
                }
            } else if (type.equals("L")) {
                synchronized (lock) {
                    remotes.remove(p[2]);
                }
            }
        } catch (Exception ignored) {
        }
    }

    // ---------- game loop ----------
    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        net = new NetManager(this);
        netOk = net.start(getContext());
        running = true;
        thread = new Thread(this, "ww-game");
        thread.start();
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        running = false;
        try {
            if (thread != null) thread.join();
        } catch (InterruptedException ignored) {
        }
        if (net != null) {
            net.send("L|" + myId);
            net.stop();
            net = null;
        }
        synchronized (lock) {
            remotes.clear();
            bullets.clear();
        }
    }

    @Override
    public void run() {
        long last = System.nanoTime();
        while (running) {
            long n = System.nanoTime();
            float dt = Math.min(0.05f, (n - last) / 1e9f);
            last = n;
            update(dt);
            Canvas c = null;
            try {
                c = getHolder().lockCanvas();
                if (c != null) drawGame(c);
            } catch (Exception ignored) {
            } finally {
                if (c != null) {
                    try {
                        getHolder().unlockCanvasAndPost(c);
                    } catch (Exception ignored) {
                    }
                }
            }
            long spent = (System.nanoTime() - n) / 1000000L;
            if (spent < 16) {
                try {
                    Thread.sleep(16 - spent);
                } catch (InterruptedException ignored) {
                }
            }
        }
    }

    private void update(float dt) {
        synchronized (lock) {
            long now = System.currentTimeMillis();

            if (!dead) {
                float jx = 0, jy = 0;
                if (movePtr != -1) {
                    jx = (moveX - moveCx) / jr;
                    jy = (moveY - moveCy) / jr;
                    float l = (float) Math.hypot(jx, jy);
                    if (l > 1f) {
                        jx /= l;
                        jy /= l;
                    }
                    if (l < 0.12f) jx = jy = 0;
                }
                moveWithCollision(jx * SPEED * dt, jy * SPEED * dt);

                if (aimPtr != -1) {
                    float ax = aimX - aimCx, ay = aimY - aimCy;
                    float l = (float) Math.hypot(ax, ay) / jr;
                    if (l > 0.15f) {
                        pangle = (float) Math.atan2(ay, ax);
                        if (l > 0.5f && now - lastShot > FIRE_DELAY) {
                            fire(now);
                        }
                    }
                }
            } else if (now >= respawnAt) {
                respawn();
            }

            // bullets
            for (Iterator<Bullet> it = bullets.iterator(); it.hasNext(); ) {
                Bullet b = it.next();
                b.x += b.dx * dt;
                b.y += b.dy * dt;
                b.life -= dt;
                boolean remove = b.life <= 0 || b.x < 0 || b.y < 0 || b.x > WORLD || b.y > WORLD;
                if (!remove) {
                    for (RectF w : walls) {
                        if (w.contains(b.x, b.y)) {
                            remove = true;
                            break;
                        }
                    }
                }
                if (!remove) {
                    float rr = (PLAYER_R + 4) * (PLAYER_R + 4);
                    if (!b.owner.equals(myId)) {
                        if (!dead && d2(b.x, b.y, px, py) < rr) {
                            remove = true;
                            takeHit(b.owner, now);
                        }
                    } else {
                        for (Remote r : remotes.values()) {
                            if (r.hp > 0 && d2(b.x, b.y, r.x, r.y) < rr) {
                                remove = true; // visual only; the victim applies the damage
                                break;
                            }
                        }
                    }
                }
                if (remove) it.remove();
            }

            // remotes smoothing / timeout
            for (Iterator<Remote> it = remotes.values().iterator(); it.hasNext(); ) {
                Remote r = it.next();
                if (now - r.seen > 4000) {
                    it.remove();
                    continue;
                }
                float k = Math.min(1f, dt * 12f);
                r.x += (r.tx - r.x) * k;
                r.y += (r.ty - r.y) * k;
            }

            // feed expiry
            for (Iterator<Feed> it = feed.iterator(); it.hasNext(); ) {
                if (now - it.next().t > 6000) it.remove();
            }

            // state broadcast
            if (now - lastSend > 70 && net != null) {
                lastSend = now;
                net.send("S|" + myId + "|" + myName + "|" + (int) px + "|" + (int) py + "|"
                        + pangle + "|" + hp + "|" + kills + "|" + myColor);
            }
        }
    }

    private void fire(long now) {
        lastShot = now;
        Bullet b = new Bullet();
        b.owner = myId;
        float c = (float) Math.cos(pangle), s = (float) Math.sin(pangle);
        b.x = px + c * 34;
        b.y = py + s * 34;
        b.dx = c * BULLET_SPEED;
        b.dy = s * BULLET_SPEED;
        b.life = BULLET_LIFE;
        bullets.add(b);
        if (net != null) {
            net.send("B|" + myId + "|" + b.x + "|" + b.y + "|" + b.dx + "|" + b.dy);
        }
    }

    private void takeHit(String owner, long now) {
        hp -= DAMAGE;
        if (hp <= 0) {
            hp = 0;
            dead = true;
            deaths++;
            respawnAt = now + 3000;
            if (net != null) net.send("K|" + owner + "|" + myId);
            addFeed(nameOf(owner) + "  ->  " + myName);
        }
    }

    private static float d2(float ax, float ay, float bx, float by) {
        float dx = ax - bx, dy = ay - by;
        return dx * dx + dy * dy;
    }

    // ---------- input ----------
    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int a = e.getActionMasked();
        int idx = e.getActionIndex();
        switch (a) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN: {
                int id = e.getPointerId(idx);
                float x = e.getX(idx), y = e.getY(idx);
                if (x < getWidth() / 2f) {
                    if (movePtr == -1) {
                        moveCx = moveX = x;
                        moveCy = moveY = y;
                        movePtr = id;
                    }
                } else if (aimPtr == -1) {
                    aimCx = aimX = x;
                    aimCy = aimY = y;
                    aimPtr = id;
                }
                break;
            }
            case MotionEvent.ACTION_MOVE:
                for (int i = 0; i < e.getPointerCount(); i++) {
                    int id = e.getPointerId(i);
                    if (id == movePtr) {
                        moveX = e.getX(i);
                        moveY = e.getY(i);
                    } else if (id == aimPtr) {
                        aimX = e.getX(i);
                        aimY = e.getY(i);
                    }
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP: {
                int id = e.getPointerId(idx);
                if (id == movePtr) movePtr = -1;
                if (id == aimPtr) aimPtr = -1;
                break;
            }
            case MotionEvent.ACTION_CANCEL:
                movePtr = -1;
                aimPtr = -1;
                break;
            default:
                break;
        }
        return true;
    }

    // ---------- drawing ----------
    private void drawGame(Canvas c) {
        int w = getWidth(), h = getHeight();
        c.drawColor(0xFF16241A);
        synchronized (lock) {
            float s = h / VIEW_H;
            float viewW = w / s;
            float camX = px - viewW / 2f, camY = py - VIEW_H / 2f;

            c.save();
            c.scale(s, s);
            c.translate(-camX, -camY);

            fill.setColor(0xFF35563A);
            c.drawRect(0, 0, WORLD, WORLD, fill);

            stroke.setColor(0x22FFFFFF);
            stroke.setStrokeWidth(2f);
            float x0 = Math.max(0, camX), x1 = Math.min(WORLD, camX + viewW);
            float y0 = Math.max(0, camY), y1 = Math.min(WORLD, camY + VIEW_H);
            for (float gx = (float) Math.floor(x0 / 100f) * 100f; gx <= x1; gx += 100f) {
                c.drawLine(gx, y0, gx, y1, stroke);
            }
            for (float gy = (float) Math.floor(y0 / 100f) * 100f; gy <= y1; gy += 100f) {
                c.drawLine(x0, gy, x1, gy, stroke);
            }
            stroke.setColor(0xFFE53935);
            stroke.setStrokeWidth(8f);
            c.drawRect(0, 0, WORLD, WORLD, stroke);

            for (RectF r : walls) {
                fill.setColor(0xFF6D6D6D);
                c.drawRect(r, fill);
                stroke.setColor(0xFF3A3A3A);
                stroke.setStrokeWidth(4f);
                c.drawRect(r, stroke);
            }

            fill.setColor(0xFFFFEB3B);
            for (Bullet b : bullets) c.drawCircle(b.x, b.y, 5f, fill);

            for (Remote r : remotes.values()) {
                if (r.hp > 0) drawPlayer(c, r.x, r.y, r.angle, COLORS[r.color], r.name, r.hp, false);
            }
            if (!dead) drawPlayer(c, px, py, pangle, COLORS[myColor], myName, hp, true);

            c.restore();
            drawHud(c, w, h);
        }
    }

    private void drawPlayer(Canvas c, float x, float y, float ang, int color, String name, int hpv, boolean me) {
        float cs = (float) Math.cos(ang), sn = (float) Math.sin(ang);
        fill.setColor(0x55000000);
        c.drawCircle(x + 4, y + 4, PLAYER_R, fill);
        stroke.setColor(0xFF222222);
        stroke.setStrokeWidth(10f);
        c.drawLine(x, y, x + cs * (PLAYER_R + 16), y + sn * (PLAYER_R + 16), stroke);
        fill.setColor(color);
        c.drawCircle(x, y, PLAYER_R, fill);
        stroke.setColor(me ? 0xFFFFFFFF : 0xFF000000);
        stroke.setStrokeWidth(me ? 4f : 2f);
        c.drawCircle(x, y, PLAYER_R, stroke);

        fill.setColor(0xFF000000);
        c.drawRect(x - 26, y - PLAYER_R - 18, x + 26, y - PLAYER_R - 10, fill);
        fill.setColor(hpv > 50 ? 0xFF4CAF50 : (hpv > 25 ? 0xFFFF9800 : 0xFFF44336));
        c.drawRect(x - 25, y - PLAYER_R - 17, x - 25 + 50f * hpv / 100f, y - PLAYER_R - 11, fill);
        text.setColor(0xFFFFFFFF);
        text.setTextSize(16f);
        text.setTextAlign(Paint.Align.CENTER);
        c.drawText(name == null ? "" : name, x, y - PLAYER_R - 24, text);
    }

    private void drawHud(Canvas c, int w, int h) {
        float d = density;
        float bx = 12 * d, by = 12 * d, bw = 180 * d, bh = 14 * d;
        fill.setColor(0x88000000);
        c.drawRect(bx, by, bx + bw, by + bh, fill);
        fill.setColor(hp > 50 ? 0xFF4CAF50 : (hp > 25 ? 0xFFFF9800 : 0xFFF44336));
        c.drawRect(bx, by, bx + bw * hp / 100f, by + bh, fill);

        text.setTextAlign(Paint.Align.LEFT);
        text.setTextSize(14 * d);
        text.setColor(0xFFFFFFFF);
        c.drawText("HP " + hp, bx + bw + 8 * d, by + bh, text);
        c.drawText("قتل: " + kills + "    موت: " + deaths, bx, by + bh + 22 * d, text);
        c.drawText("اللاعبون: " + (remotes.size() + 1), bx, by + bh + 42 * d, text);

        float fy = by + bh + 66 * d;
        text.setTextSize(13 * d);
        text.setColor(0xFFFFCC80);
        for (Feed f : feed) {
            c.drawText(f.text, bx, fy, text);
            fy += 18 * d;
        }

        // minimap
        float mm = 120 * d, mx = w - mm - 12 * d, my = 12 * d;
        fill.setColor(0x77000000);
        c.drawRect(mx, my, mx + mm, my + mm, fill);
        fill.setColor(0xFF777777);
        for (RectF r : walls) {
            c.drawRect(mx + r.left / WORLD * mm, my + r.top / WORLD * mm,
                    mx + r.right / WORLD * mm, my + r.bottom / WORLD * mm, fill);
        }
        for (Remote r : remotes.values()) {
            if (r.hp <= 0) continue;
            fill.setColor(COLORS[r.color]);
            c.drawCircle(mx + r.x / WORLD * mm, my + r.y / WORLD * mm, 3 * d, fill);
        }
        if (!dead) {
            fill.setColor(0xFFFFFFFF);
            c.drawCircle(mx + px / WORLD * mm, my + py / WORLD * mm, 3.5f * d, fill);
        }

        // scoreboard
        List<Score> list = new ArrayList<Score>();
        Score me = new Score();
        me.name = myName;
        me.kills = kills;
        me.color = COLORS[myColor];
        me.me = true;
        list.add(me);
        for (Remote r : remotes.values()) {
            Score sc = new Score();
            sc.name = r.name;
            sc.kills = r.kills;
            sc.color = COLORS[r.color];
            list.add(sc);
        }
        Collections.sort(list, new Comparator<Score>() {
            @Override
            public int compare(Score a, Score b) {
                return b.kills - a.kills;
            }
        });
        float sy = my + mm + 20 * d;
        text.setTextSize(13 * d);
        for (int i = 0; i < Math.min(5, list.size()); i++) {
            Score sc = list.get(i);
            text.setColor(sc.me ? 0xFFFFFFFF : sc.color);
            c.drawText((i + 1) + ". " + sc.name + "  " + sc.kills, mx, sy, text);
            sy += 17 * d;
        }

        // status
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(14 * d);
        text.setColor(0xFFFFFFFF);
        if (!netOk) {
            c.drawText("تعذّر فتح الشبكة - تأكد من الاتصال بالواي فاي", w / 2f, 30 * d, text);
        } else if (remotes.isEmpty()) {
            c.drawText("بانتظار لاعبين على نفس الشبكة...", w / 2f, 30 * d, text);
        }

        // joysticks
        stroke.setStrokeWidth(3f * d);
        stroke.setColor(0x55FFFFFF);
        fill.setColor(0x33FFFFFF);
        if (movePtr == -1) {
            c.drawCircle(w * 0.15f, h * 0.72f, jr, stroke);
        } else {
            drawStick(c, moveCx, moveCy, moveX, moveY);
        }
        if (aimPtr == -1) {
            c.drawCircle(w * 0.85f, h * 0.72f, jr, stroke);
            text.setColor(0x88FFFFFF);
            c.drawText("صوّب + أطلق", w * 0.85f, h * 0.72f + jr + 20 * d, text);
        } else {
            drawStick(c, aimCx, aimCy, aimX, aimY);
        }

        if (dead) {
            fill.setColor(0xAA000000);
            c.drawRect(0, 0, w, h, fill);
            long left = Math.max(0, (respawnAt - System.currentTimeMillis()) / 1000 + 1);
            text.setColor(0xFFFFFFFF);
            text.setTextSize(24 * d);
            c.drawText("تم إقصاؤك - إعادة الظهور بعد " + left, w / 2f, h / 2f, text);
        }
    }

    private void drawStick(Canvas c, float cx, float cy, float x, float y) {
        float dx = x - cx, dy = y - cy;
        float l = (float) Math.hypot(dx, dy);
        if (l > jr) {
            dx = dx / l * jr;
            dy = dy / l * jr;
        }
        stroke.setColor(0x88FFFFFF);
        c.drawCircle(cx, cy, jr, stroke);
        fill.setColor(0x66FFFFFF);
        c.drawCircle(cx + dx, cy + dy, jr * 0.45f, fill);
    }
}
