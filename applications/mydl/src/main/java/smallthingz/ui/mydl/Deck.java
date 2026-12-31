package smallthingz.ui.mydl;

import android.app.Activity;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.text.*;
import android.view.*;
import android.widget.*;

public final class Deck extends ScrollView {
  public interface Actions {
    void begin(String link, int lanes, int limit, boolean unpack);
    void folder();
  }
  private final int ink = 0xfff0f4f6, accent = 0xffaaf3ce, quiet = 0xffa2b2c5,
                    paper = 0xff10151e, tile = 0xff202938;
  private final EditText address, limit;
  private final LinearLayout jobs;
  private final Button lanes;
  private int count = 4;
  private int dp(int n) {
    return Math.round(n * getResources().getDisplayMetrics().density);
  }
  private GradientDrawable fill(int color, int r) {
    GradientDrawable bg = new GradientDrawable();
    bg.setColor(color);
    bg.setCornerRadius(dp(r));
    return bg;
  }
  private LinearLayout line(boolean h) {
    LinearLayout v = new LinearLayout(getContext());
    v.setOrientation(h ? 0 : 1);
    v.setGravity(Gravity.CENTER_VERTICAL);
    return v;
  }
  private TextView label(String v, int size, int color) {
    TextView t = new TextView(getContext());
    t.setText(v);
    t.setTextColor(color);
    t.setTextSize(size);
    t.setTypeface(Typeface.create(
        size > 23 ? "sans-serif-condensed" : "sans-serif-medium", 0));
    t.setPadding(0, dp(8), 0, dp(8));
    return t;
  }
  private void flex(LinearLayout v, View child) {
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
    p.setMarginEnd(dp(10));
    v.addView(child, p);
  }
  private Button button(String name, boolean main, Runnable fn) {
    Button b = new Button(getContext());
    b.setAllCaps(false);
    b.setText(name);
    b.setTextSize(15);
    b.setMinHeight(dp(48));
    b.setTextColor(main ? paper : accent);
    b.setBackground(fill(main ? accent : tile, 14));
    b.setPadding(dp(15), 0, dp(15), 0);
    b.setOnClickListener(v -> {
      v.animate().alpha(.75f).setDuration(70).withEndAction(
          () -> v.animate().alpha(1).setDuration(120));
      fn.run();
    });
    return b;
  }
  private EditText field(String hint) {
    EditText e = new EditText(getContext());
    e.setHint(hint);
    e.setHintTextColor(quiet);
    e.setTextColor(ink);
    e.setSingleLine();
    e.setTextSize(16);
    e.setBackground(fill(tile, 14));
    e.setMinHeight(dp(50));
    e.setPadding(dp(14), 0, dp(14), 0);
    return e;
  }
  public Deck(Activity host, Actions a) {
    super(host);
    setBackgroundColor(paper);
    setVerticalScrollBarEnabled(false);
    setFillViewport(true);
    setOnApplyWindowInsetsListener((v, i) -> {
      v.setPadding(i.getSystemWindowInsetLeft(), i.getSystemWindowInsetTop(),
                   i.getSystemWindowInsetRight(),
                   i.getSystemWindowInsetBottom());
      return i;
    });
    LinearLayout outer = line(false);
    outer.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
    addView(outer);
    LinearLayout box = line(false);
    int pad = dp(20);
    box.setPadding(pad, pad, pad, pad);
    outer.addView(box, new LinearLayout.LayoutParams(-1, -2));
    addOnLayoutChangeListener((v, l, t, r, b, pl, pt, pr, pb) -> {
      int w =
          Math.min(dp(674), getWidth() - getPaddingLeft() - getPaddingRight());
      if (w > 0 && box.getLayoutParams().width != w) {
        box.getLayoutParams().width = w;
        box.requestLayout();
      }
    });
    LinearLayout top = line(true);
    flex(top, label("mydl", 34, ink));
    top.addView(button("Downloads", false, a::folder));
    box.addView(top);
    box.addView(label("New transfer", 16, quiet));
    address = field("Paste a link or magnet");
    address.setInputType(InputType.TYPE_CLASS_TEXT |
                         InputType.TYPE_TEXT_VARIATION_URI);
    box.addView(address);
    LinearLayout opts = line(true);
    opts.setPadding(0, dp(12), 0, dp(8));
    lanes = button("4 lanes", false, this::cycle);
    flex(opts, lanes);
    limit = field("KiB/s cap");
    limit.setInputType(InputType.TYPE_CLASS_NUMBER);
    limit.setFilters(new InputFilter[] {new InputFilter.LengthFilter(8)});
    flex(opts, limit);
    box.addView(opts);
    Switch unzip = new Switch(host);
    unzip.setText("Extract archives while downloading");
    unzip.setTextColor(ink);
    unzip.setTextSize(15);
    unzip.setMinHeight(dp(54));
    unzip.setThumbTintList(new android.content.res.ColorStateList(
        new int[][] {{android.R.attr.state_checked}, {}},
        new int[] {accent, quiet}));
    box.addView(unzip);
    box.addView(button("Start download  ↓", true, () -> {
      String text = address.getText().toString().trim();
      if (!text.startsWith("content://") &&
          !text.matches("(https?://|davs?://|ftp://|magnet:[?])\\S+")) {
        address.setError("Enter a download link");
        return;
      }
      a.begin(text, count,
              limit.length() > 0 ? Integer.parseInt(limit.getText().toString())
                                 : 0,
              unzip.isChecked());
      address.setText("");
    }));
    TextView heading = label("Transfers", 23, ink);
    heading.setPadding(0, dp(28), 0, dp(10));
    box.addView(heading);
    jobs = line(false);
    box.addView(jobs);
  }
  private void cycle() {
    count = count == 16 ? 1 : count * 2;
    lanes.setText(count == 1 ? "1 lane" : count + " lanes");
  }
  public String draft() { return address.getText().toString(); }
  public void link(String value) {
    address.setText(value);
    address.setSelection(0);
    smoothScrollTo(0, 0);
  }
  public void clear() { jobs.removeAllViews(); }
  public void empty() { jobs.addView(label("Your queue is clear", 16, quiet)); }
  public void job(String title, String state, String action, Runnable fn) {
    LinearLayout row = line(true), info = line(false);
    TextView name = label(title, 17, ink);
    name.setMaxLines(2);
    name.setEllipsize(TextUtils.TruncateAt.END);
    info.addView(name);
    TextView detail = label(state, 14, quiet);
    detail.setPadding(0, 0, 0, dp(10));
    info.addView(detail);
    flex(row, info);
    row.addView(button(action, false, fn));
    jobs.addView(row);
    java.util.regex.Matcher match =
        java.util.regex.Pattern.compile("([0-9]+)%").matcher(state);
    if (match.find()) {
      ProgressBar bar = new ProgressBar(
          getContext(), null, android.R.attr.progressBarStyleHorizontal);
      bar.setProgressTintList(
          android.content.res.ColorStateList.valueOf(accent));
      bar.setProgress(Integer.parseInt(match.group(1)));
      jobs.addView(bar, -1, dp(6));
    }
  }
}
