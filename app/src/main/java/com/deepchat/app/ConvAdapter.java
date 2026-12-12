package com.deepchat.app;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;

/** 侧边栏的对话列表 */
public final class ConvAdapter extends BaseAdapter {

    public interface Actions {
        void onOpen(int index);

        void onDelete(int index);
    }

    private final Context ctx;
    private final ArrayList<Conversation> items;
    private final Actions actions;
    private final SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA);

    public ConvAdapter(Context ctx, ArrayList<Conversation> items, Actions actions) {
        this.ctx = ctx;
        this.items = items;
        this.actions = actions;
    }

    @Override
    public int getCount() {
        return items.size();
    }

    @Override
    public Object getItem(int position) {
        return items.get(position);
    }

    @Override
    public long getItemId(int position) {
        return position;
    }

    @Override
    public View getView(final int position, View convertView, ViewGroup parent) {
        View v = convertView;
        if (v == null) {
            v = LayoutInflater.from(ctx).inflate(R.layout.item_conv, parent, false);
        }
        final Conversation cv = items.get(position);
        TextView title = (TextView) v.findViewById(R.id.title);
        TextView time = (TextView) v.findViewById(R.id.time);
        TextView del = (TextView) v.findViewById(R.id.del);

        title.setText(cv.displayTitle());
        long t = cv.updated > 0 ? cv.updated : System.currentTimeMillis();
        time.setText(fmt.format(new Date(t)) + " · " + cv.turns.size() + " 轮");

        v.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                if (actions != null) actions.onOpen(position);
            }
        });
        del.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                if (actions != null) actions.onDelete(position);
            }
        });
        return v;
    }
}
