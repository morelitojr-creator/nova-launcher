package com.novaos.launcher;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.view.ViewGroup;

/**
 * Fullscreen host for a Nova mini-app: behaves like a real Android app
 * (own activity, system back finishes it, no window chrome). The same
 * pane views also run in floating windows (long-press in the drawer).
 */
public final class NovaAppActivity extends Activity {
    static final String EXTRA_TOOL = "tool";

    private NovaToolPane pane;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        NovaTheme.immersive(this);
        ScreenSaver.attach(this);
        String tool = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_TOOL);
        pane = createPane(tool);
        if (pane == null) {
            finish();
            return;
        }
        setContentView(pane, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
            pane.setScaleX(0.97f);
            pane.setScaleY(0.97f);
            pane.setAlpha(0f);
            pane.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(420L)
                    .setInterpolator(new SpringInterpolator(0.62f, 420L)).start();
        }
    }

    private NovaToolPane createPane(String tool) {
        if (tool == null) return null;
        switch (tool) {
            case "notes": return new NovaNotesPane(this);
            case "reminders": return new NovaRemindersPane(this);
            case "calculator": return new NovaCalculatorPane(this);
            case "files":
            case "archive": return new NovaArchivePane(this);
            case "albums": return new NovaAlbumsPane(this);
            case "optimizer": return new NovaOptimizerPane(this, () -> { });
            case "stats": return new NovaStatsPane(this);
            case "timer": return new NovaTimerPane(this);
            case "help": return new NovaHelpPane(this);
            case "search": return new NovaSearchPane(this);
            case "diff": return new NovaDiffPane(this);
            case "music": return new NovaMusicPane(this);
            case "tabcast": return new NovaTabCastPane(this);
            case "games": return new NovaGamesPane(this);
            default: return null;
        }
    }

    @Override
    public void onBackPressed() {
        if (pane != null && pane.onBack()) return;
        super.onBackPressed();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (pane instanceof NovaArchivePane) ((NovaArchivePane) pane).refreshAccess();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (pane instanceof NovaAlbumsPane && requestCode == NovaAlbumsPane.REQUEST_DELETE) {
            ((NovaAlbumsPane) pane).onDeleteResult(resultCode == RESULT_OK);
            return;
        }
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        if (pane instanceof NovaFilesPane) {
            if (requestCode == NovaWorkspace.REQUEST_PICK_FILE) {
                ((NovaFilesPane) pane).onPicked(data.getData());
            } else if (requestCode == NovaFilesPane.REQUEST_TREE) {
                ((NovaFilesPane) pane).onTreePicked(data.getData());
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == NovaAlbumsPane.REQUEST_PERMISSION && pane instanceof NovaAlbumsPane) {
            ((NovaAlbumsPane) pane).onPermission(grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED);
        }
        if (requestCode == NovaArchivePane.REQUEST_PERM && pane instanceof NovaArchivePane) {
            ((NovaArchivePane) pane).refreshAccess();
        }
        if (requestCode == NovaMusicPane.REQUEST_MUSIC && pane instanceof NovaMusicPane) {
            boolean granted = grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            ((NovaMusicPane) pane).onMusicPermission(granted);
        }
    }
    @Override
    public void onUserInteraction() {
        super.onUserInteraction();
        ScreenSaver.poke(this);
    }

    @Override
    protected void onDestroy() {
        ScreenSaver.detach(this);
        super.onDestroy();
    }

}
