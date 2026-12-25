package net.kdt.pojavlaunch.customcontrols.handleview;

import android.annotation.SuppressLint;
import android.content.Context;
import android.util.AttributeSet;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;

import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.R;
import net.kdt.pojavlaunch.customcontrols.ControlLayout;
import net.kdt.pojavlaunch.customcontrols.buttons.ControlInterface;

@SuppressLint("AppCompatCustomView")
public class DeleteButton extends Button implements ActionButtonInterface {
    public DeleteButton(Context context) {super(context); init();}
    public DeleteButton(Context context, @Nullable AttributeSet attrs) {super(context, attrs); init();}

    public void init() {
        setOnClickListener(this);
        ActionRow.stylePill(this, true);
        setAllCaps(true);
        setText(R.string.global_delete);

    }

    private ControlInterface mCurrentlySelectedButton = null;

    @Override
    public boolean shouldBeVisible() {
        return mCurrentlySelectedButton != null;
    }

    @Override
    public void setFollowedView(ControlInterface view) {
        mCurrentlySelectedButton = view;
    }

    @Override
    public void onClick() {
        ControlInterface target = mCurrentlySelectedButton;
        mCurrentlySelectedButton = null;
        setVisibility(GONE);
        if(target == null) return;

        View targetView = target.getControlView();
        if(targetView == null || !(targetView.getParent() instanceof ControlLayout)){
            // Already detached (e.g. stale row after the control disappeared).
            hideParentRow();
            return;
        }
        try {
            target.removeButton();
        } catch (Throwable t) {
            Log.w("EvaraControls", "Could not delete control", t);
        } finally {
            hideParentRow();
        }
    }

    private void hideParentRow() {
        if(getParent() instanceof ViewGroup){
            ViewGroup parent = (ViewGroup) getParent();
            if(parent instanceof ActionRow) ((ActionRow) parent).hide();
        }
    }
}
