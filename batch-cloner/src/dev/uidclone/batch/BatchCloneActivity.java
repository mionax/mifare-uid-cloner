package dev.uidclone.batch;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.nfc.NfcAdapter;
import android.nfc.Tag;
import android.nfc.tech.MifareClassic;
import android.os.Bundle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;

/**
 * Batch MIFARE Classic UID cloner for gen2 magic cards (CUID/FUID, block 0 writable).
 *
 * Enter a target 4-byte UID and the 11 bytes that follow UID+BCC in block 0
 * (SAK + ATQA + manufacturer bytes). While this activity is in front, every
 * new card placed on the NFC antenna gets block 0 rewritten, then verified on
 * the next tap (the new UID equals the target).
 *
 * Build: see build.sh
 */
public class BatchCloneActivity extends Activity implements NfcAdapter.ReaderCallback {

    private static final String TAG = "BatchClone";
    private static final String KEY_A_HEX = "FFFFFFFFFFFF";
    // Sample/placeholder values only. Replace with the UID you are authorised to clone.
    private static final String DEFAULT_UID = "11223344";
    private static final String DEFAULT_BLOCK0_REST = "0804006263646566676869";

    private NfcAdapter adapter;
    private EditText uidInput;
    private EditText restInput;
    private TextView statusView;
    private TextView countView;
    private TextView logView;
    private Button applyButton;

    private String targetUid = DEFAULT_UID;
    private byte[] targetBlock0 = buildBlock0(DEFAULT_UID, DEFAULT_BLOCK0_REST);
    private int successCount = 0;
    private long lastTapAt = 0L;
    private String lastUidSeen = "";
    private File logFile;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        logFile = new File(getExternalFilesDir(null), "batch_clone.log");
        adapter = NfcAdapter.getDefaultAdapter(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(32, 24, 32, 24);
        root.setBackgroundColor(Color.parseColor("#121212"));

        TextView title = new TextView(this);
        title.setText("批量克隆 MIFARE UID（仅限 2 代魔术卡）");
        title.setTextColor(Color.WHITE);
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView label1 = new TextView(this);
        label1.setText("目标 UID（4 字节，8 位十六进制）");
        label1.setTextColor(Color.LTGRAY);
        label1.setPadding(0, 16, 0, 0);
        root.addView(label1);

        uidInput = new EditText(this);
        uidInput.setText(DEFAULT_UID);
        uidInput.setSingleLine(true);
        uidInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        uidInput.setTextColor(Color.WHITE);
        uidInput.setHintTextColor(Color.GRAY);
        root.addView(uidInput);

        TextView label2 = new TextView(this);
        label2.setText("块 0 其余部分（22 位十六进制 = SAK+ATQA+厂商数据）");
        label2.setTextColor(Color.LTGRAY);
        label2.setPadding(0, 8, 0, 0);
        root.addView(label2);

        restInput = new EditText(this);
        restInput.setText(DEFAULT_BLOCK0_REST);
        restInput.setSingleLine(true);
        restInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        restInput.setTextColor(Color.WHITE);
        root.addView(restInput);

        applyButton = new Button(this);
        applyButton.setText("应用目标并开始批量（保持前台，连续贴卡）");
        applyButton.setAllCaps(false);
        applyButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                applySettings();
            }
        });
        root.addView(applyButton);

        statusView = new TextView(this);
        statusView.setTextColor(Color.parseColor("#81C784"));
        statusView.setTextSize(16);
        statusView.setPadding(0, 16, 0, 4);
        root.addView(statusView);

        countView = new TextView(this);
        countView.setTextColor(Color.parseColor("#FFD54F"));
        countView.setTextSize(20);
        countView.setPadding(0, 0, 0, 8);
        root.addView(countView);

        ScrollView scroll = new ScrollView(this);
        logView = new TextView(this);
        logView.setTextColor(Color.parseColor("#E0E0E0"));
        logView.setTextSize(12);
        logView.setTypeface(Typeface.MONOSPACE);
        scroll.addView(logView);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        applySettings();
        appendLog("就绪。目标 UID=" + targetUid + "，块0=" + toHex(targetBlock0));
        if (adapter == null || !adapter.isEnabled()) {
            appendLog("警告：NFC 未开启或设备不支持 NFC");
        }
    }

    private void applySettings() {
        String uid = uidInput.getText().toString().trim().toUpperCase(Locale.US);
        String rest = restInput.getText().toString().trim().toUpperCase(Locale.US);
        if (!uid.matches("[0-9A-F]{8}")) {
            statusView.setText("UID 必须是 8 位十六进制（4 字节）");
            return;
        }
        if (!rest.matches("[0-9A-F]{22}")) {
            statusView.setText("块0其余必须是 22 位十六进制（11 字节）");
            return;
        }
        targetUid = uid;
        targetBlock0 = buildBlock0(uid, rest);
        statusView.setText("当前目标 UID=" + targetUid + "  块0=" + toHex(targetBlock0));
        appendLog("应用目标：UID=" + targetUid + " 块0=" + toHex(targetBlock0));
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (adapter != null) {
            int flags = NfcAdapter.FLAG_READER_NFC_A
                    | NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK
                    | NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS;
            adapter.enableReaderMode(this, this, flags, null);
            appendLog("读卡器已开启（NFC-A）");
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (adapter != null) {
            adapter.disableReaderMode(this);
        }
    }

    @Override
    public void onTagDiscovered(Tag tag) {
        final String uidHex = toHex(tag.getId()).toUpperCase(Locale.US);
        final long now = System.currentTimeMillis();
        if (uidHex.equals(lastUidSeen) && now - lastTapAt < 1200L) {
            return; // debounce one physical tap
        }
        lastUidSeen = uidHex;
        lastTapAt = now;

        final String target = targetUid;

        // Already cloned: this is the verification tap.
        if (uidHex.equals(target)) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    statusView.setText("已验证 ✓  UID=" + target);
                }
            });
            appendLog("已验证：UID=" + uidHex);
            vibrate(40);
            return;
        }

        String err = null;
        try {
            MifareClassic mfc = MifareClassic.get(tag);
            if (mfc == null) {
                err = "不是 MIFARE Classic 卡";
            } else {
                mfc.connect();
                try {
                    if (!mfc.authenticateSectorWithKeyA(0, hexToBytes(KEY_A_HEX))) {
                        err = "Key A 认证失败（请贴正/重试）";
                    } else {
                        byte[] block0 = targetBlock0;
                        mfc.writeBlock(0, block0);
                        // Some CUID cards drop the RF link right after block 0 changes UID;
                        // a read failure here is fine, the next tap verifies the UID.
                        try {
                            byte[] rb = mfc.readBlock(0);
                            if (!Arrays.equals(rb, block0)) {
                                err = "回读不一致: " + toHex(rb);
                            }
                        } catch (Throwable ignore) {
                        }
                    }
                } finally {
                    try { mfc.close(); } catch (Throwable ignored) {}
                }
            }
        } catch (Throwable t) {
            err = t.getClass().getSimpleName() + ": " + t.getMessage();
        }

        final String errFinal = err;
        if (errFinal == null) {
            successCount++;
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    countView.setText("本页成功写入：" + successCount + " 张");
                    statusView.setText("写入成功 #" + successCount + "  " + uidHex
                            + " → " + target);
                }
            });
            appendLog("写入成功 #" + successCount + "：原UID " + uidHex + " → "
                    + target + " 块0=" + toHex(targetBlock0));
            vibrate(120);
        } else {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    statusView.setText("失败：" + errFinal);
                }
            });
            appendLog("失败：原UID " + uidHex + " 错误=" + errFinal);
            vibrate(new long[]{0, 80, 80, 80});
        }
    }

    private void vibrate(long ms) {
        try {
            Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
            if (v != null) {
                v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
            }
        } catch (Throwable ignored) {
        }
    }

    private void vibrate(long[] pattern) {
        try {
            Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
            if (v != null) {
                v.vibrate(VibrationEffect.createWaveform(pattern, -1));
            }
        } catch (Throwable ignored) {
        }
    }

    private void appendLog(final String line) {
        final String stamped = new SimpleDateFormat("HH:mm:ss", Locale.US)
                .format(new Date()) + "  " + line;
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                logView.append(stamped + "\n");
            }
        });
        try {
            if (logFile != null) {
                PrintWriter pw = new PrintWriter(new OutputStreamWriter(
                        new FileOutputStream(logFile, true), "UTF-8"), true);
                pw.println(stamped);
                pw.close();
            }
        } catch (Throwable ignored) {
        }
    }

    /** block0 = UID(4) + BCC(1) + rest(11). BCC is XOR of the 4 UID bytes. */
    private static byte[] buildBlock0(String uidHex, String restHex) {
        byte[] uid = hexToBytes(uidHex);
        byte[] rest = hexToBytes(restHex);
        byte bcc = 0;
        for (byte b : uid) {
            bcc ^= b;
        }
        byte[] out = new byte[16];
        System.arraycopy(uid, 0, out, 0, 4);
        out[4] = (byte) bcc;
        System.arraycopy(rest, 0, out, 5, 11);
        return out;
    }

    static byte[] hexToBytes(String s) {
        int n = s.length() / 2;
        byte[] out = new byte[n];
        for (int i = 0; i < n; i++) {
            out[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    static String toHex(byte[] data) {
        StringBuilder sb = new StringBuilder(data.length * 2);
        for (byte b : data) {
            sb.append(String.format("%02X", b & 0xFF));
        }
        return sb.toString();
    }
}
