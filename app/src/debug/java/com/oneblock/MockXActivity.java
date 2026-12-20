package com.oneblock;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * 调试用的假 X 页面。只在 debug 包里，用来核对选择器和菜单层级，不会打开真实 X，也不会拉黑真实账号。
 *
 * adb shell am start -n com.oneblock/.MockXActivity
 * adb shell am start -n com.oneblock/.MockXActivity --ez nested true
 */
public class MockXActivity extends Activity {

    private TextView status;
    private LinearLayout sheet;
    private boolean nested;
    private String pendingUser = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        nested = getIntent() != null && getIntent().getBooleanExtra("nested", false);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);

        status = new TextView(this);
        status.setText("模拟时间线，未屏蔽");
        status.setPadding(32, 32, 32, 16);
        status.setTextSize(16f);
        root.addView(status);

        ScrollView scroll = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        String[] users = new String[] {"@alice", "@bob", "@cara"};
        for (int i = 0; i < users.length; i++) {
            list.addView(postRow(users[i], i));
        }
        scroll.addView(list);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setBackgroundColor(0xfff3f4f6);
        sheet.setVisibility(View.GONE);
        root.addView(sheet);

        setContentView(root);
    }

    private View postRow(final String user, int index) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(24, 48, 24, 48);
        row.setMinimumHeight(index == 1 ? 520 : 420);

        TextView handle = new TextView(this);
        handle.setText(user);
        handle.setTextSize(18f);
        handle.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Button more = new Button(this);
        more.setText("···");
        more.setContentDescription("发帖选项");
        more.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openMenu(user);
            }
        });

        row.addView(handle);
        row.addView(more);
        return row;
    }

    private void openMenu(final String user) {
        pendingUser = user;
        sheet.removeAllViews();
        sheet.setVisibility(View.VISIBLE);
        if (nested) {
            final Button handle = new Button(this);
            handle.setText(user);
            handle.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showBlockActions(user);
                }
            });
            sheet.addView(handle);
            status.setText("已打开菜单，屏蔽在 " + user + " 里面");
            return;
        }
        showBlockActions(user);
    }

    private void showBlockActions(final String user) {
        sheet.removeAllViews();
        sheet.setVisibility(View.VISIBLE);
        Button block = new Button(this);
        block.setText("屏蔽 " + user);
        block.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showConfirm(user);
            }
        });
        Button report = new Button(this);
        report.setText("举报");
        sheet.addView(block);
        sheet.addView(report);
        status.setText("菜单已展开：" + user);
    }

    private void showConfirm(final String user) {
        sheet.removeAllViews();
        final Button confirm = new Button(this);
        confirm.setText("屏蔽");
        confirm.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sheet.setVisibility(View.GONE);
                sheet.removeAllViews();
                status.setText("模拟已屏蔽 " + user);
            }
        });
        Button cancel = new Button(this);
        cancel.setText("取消");
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sheet.setVisibility(View.GONE);
                status.setText("已取消，未屏蔽");
            }
        });
        sheet.addView(confirm);
        sheet.addView(cancel);
        status.setText("等待确认 " + user);
    }
}
