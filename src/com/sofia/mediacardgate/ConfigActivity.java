package com.sofia.mediacardgate;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/** 输入包名 + 保存 即加入白名单；列表里可逐个删除 */
public class ConfigActivity extends Activity {

    static final String PREFS = "wl";
    static final String KEY = "packages";
    static final String DEFAULT = "com.tencent.qqmusic,com.netease.cloudmusic";

    private final LinkedHashSet<String> selected = new LinkedHashSet<>();
    private final List<String> rows = new ArrayList<>();
    private EntryAdapter adapter;
    private EditText input;
    private TextView status;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        load();

        int pad = dp(16);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#121316"));
        root.setPadding(pad, pad, pad, 0);

        TextView head = new TextView(this);
        head.setTextColor(Color.WHITE);
        head.setTextSize(15f);
        head.setText("媒体卡片白名单\n只有下面列表里的包能显示媒体卡片");
        root.addView(head);

        status = new TextView(this);
        status.setTextColor(Color.parseColor("#8A8F98"));
        status.setTextSize(12f);
        status.setPadding(0, dp(6), 0, dp(10));
        root.addView(status);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);

        input = new EditText(this);
        input.setHint("输入包名，如 com.tencent.qqmusic");
        input.setHintTextColor(Color.parseColor("#6B7280"));
        input.setTextColor(Color.WHITE);
        input.setTextSize(14f);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        row.addView(input, lp);

        Button add = new Button(this);
        add.setText("保存");
        row.addView(add);
        root.addView(row);

        Button reset = new Button(this);
        reset.setText("恢复默认（QQ音乐 + 网易云）");
        root.addView(reset);

        ListView lv = new ListView(this);
        root.addView(lv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        adapter = new EntryAdapter();
        lv.setAdapter(adapter);
        setContentView(root);

        add.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String pkg = input.getText() == null ? "" : input.getText().toString().trim();
                if (pkg.isEmpty()) {
                    toast("先填包名");
                    return;
                }
                pkg = pkg.replace(' ', ' ');
                if (!pkg.matches("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")) {
                    toast("这不像包名：" + pkg);
                    return;
                }
                if (selected.contains(pkg)) {
                    toast("已经在名单里了");
                    return;
                }
                selected.add(pkg);
                save();
                input.setText("");
                refresh();
                toast("已加入：" + pkg);
            }
        });

        reset.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selected.clear();
                for (String p : DEFAULT.split(",")) selected.add(p.trim());
                save();
                refresh();
                toast("已恢复默认");
            }
        });

        refresh();
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private void load() {
        SharedPreferences sp = getSharedPreferences(PREFS, 0);
        String raw = sp.getString(KEY, DEFAULT);
        for (String s : raw.split("[,;\\s]+")) {
            s = s.trim();
            if (!s.isEmpty()) selected.add(s);
        }
    }

    private void save() {
        StringBuilder sb = new StringBuilder();
        for (String s : selected) {
            if (sb.length() > 0) sb.append(',');
            sb.append(s);
        }
        getSharedPreferences(PREFS, 0).edit().putString(KEY, sb.toString()).apply();
    }

    private void refresh() {
        rows.clear();
        rows.addAll(selected);
        adapter.notifyDataSetChanged();
        status.setText("当前 " + selected.size() + " 个包，改完 2 秒内生效，不需要重启");
    }

    private final class EntryAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return rows.size();
        }

        @Override
        public Object getItem(int i) {
            return rows.get(i);
        }

        @Override
        public long getItemId(int i) {
            return i;
        }

        @Override
        public View getView(int pos, View cv, ViewGroup parent) {
            LinearLayout row;
            TextView tv;
            Button del;
            if (cv instanceof LinearLayout) {
                row = (LinearLayout) cv;
                tv = (TextView) row.getChildAt(0);
                del = (Button) row.getChildAt(1);
            } else {
                row = new LinearLayout(ConfigActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                tv = new TextView(ConfigActivity.this);
                tv.setTextColor(Color.WHITE);
                tv.setTextSize(14f);
                row.addView(tv, new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                del = new Button(ConfigActivity.this);
                del.setText("删除");
                row.addView(del);
            }
            final String pkg = rows.get(pos);
            tv.setText(pkg);
            del.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selected.remove(pkg);
                    save();
                    refresh();
                    toast("已移除：" + pkg);
                }
            });
            return row;
        }
    }
}
