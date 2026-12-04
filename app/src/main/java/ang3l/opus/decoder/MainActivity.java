package ang3l.opus.decoder;

import android.app.Activity;
import android.content.DialogInterface;
import android.content.Intent;
import android.nfc.NfcAdapter;
import android.os.Bundle;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import android.util.Log;
import android.widget.Toast;

public class MainActivity extends AppCompatActivity implements CardReader.AccountCallback{

    public static final String TAG = "CardReaderFragment";
    // Recommend NfcAdapter flags for reading from other Android devices. Indicates that this
    // activity is interested in NFC-A devices (including other Android devices), and that the
    // system should not check for the presence of NDEF-formatted data (e.g. Android Beam).
    public static int FLAG_MIFARE =
            NfcAdapter.FLAG_READER_NFC_A | NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK;
    public static int FLAG_OPUS =
            NfcAdapter.FLAG_READER_NFC_B | NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK;
    public CardReader mCardReader;
    private long mLastEnumerationToastAt = 0L;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        Utils.applySystemBarInsets(this);
        Contract.loadProductCodes(this);
        mCardReader = new CardReader(this);
        // Check if full enumeration mode was requested
        if (getIntent().getBooleanExtra("fullEnumeration", false)) {
            mCardReader.setFullEnumeration(true);
        }
    }

    @Override
    public void onPause() {
        super.onPause();
        //disableReaderMode();
    }

    @Override
    public void onResume() {
        super.onResume();
        enableReaderMode();
    }

    private void enableReaderMode() {
        Log.i(TAG, "Enabling reader mode");
        Activity activity = this;
        NfcAdapter nfc = NfcAdapter.getDefaultAdapter(activity);
        if (nfc == null) {
            // No NFC hardware (e.g. emulator) - nothing to enable.
            Log.w(TAG, "NFC not available on this device");
            return;
        }
        if (!nfc.isEnabled()) {
            AlertDialog alertDialog = new AlertDialog.Builder(MainActivity.this).create();
            alertDialog.setTitle(getString(R.string.disable_title));
            alertDialog.setMessage(getString(R.string.nfc_disable));
            alertDialog.setButton(AlertDialog.BUTTON_NEUTRAL, "OK",
                    new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface dialog, int which) {
                            dialog.dismiss();
                            startActivity(new Intent(android.provider.Settings.ACTION_WIRELESS_SETTINGS));

                        }
                    });
            alertDialog.show();
        }
        else {
            nfc.enableReaderMode(activity, mCardReader, FLAG_MIFARE | FLAG_OPUS, null);
        }
    }

    private void disableReaderMode() {
        Log.i(TAG, "Disabling reader mode");
        Activity activity = this;
        NfcAdapter nfc = NfcAdapter.getDefaultAdapter(activity);
        if (nfc != null) {
            nfc.disableReaderMode(activity);
        }
    }

    public void onAccountReceived(final Card myCard) {
        this.runOnUiThread(new Runnable() {
            public void run() {
                if(myCard != null) {
                    boolean returnResult = getIntent().getBooleanExtra("returnResult", false);
                    if (returnResult) {
                        // Return card to caller (CardHistoryActivity)
                        Intent data = new Intent();
                        data.putExtra("Card", myCard);
                        setResult(RESULT_OK, data);
                        finish();
                    } else {
                        StartNewActivity(myCard);
                    }
                }
            }
        });
    }

    @Override
    public void onTagUnsupported(final String reason) {
        runOnUiThread(new Runnable() {
            public void run() {
                Toast.makeText(MainActivity.this, reason, Toast.LENGTH_LONG).show();
            }
        });
    }

    /**
     * Deep-enumeration progress is reported from the reader thread.  Toast
     * updates are throttled so a 600-probe fallback does not flood the UI.
     */
    @Override
    public void onEnumerationProgress(final String message) {
        final long now = System.currentTimeMillis();
        boolean important = message.contains("starting")
                || message.contains("done")
                || message.contains("aborted")
                || message.contains("reconnecting");
        if (!important && now - mLastEnumerationToastAt < 600L) return;
        mLastEnumerationToastAt = now;
        runOnUiThread(new Runnable() {
            public void run() {
                Toast.makeText(MainActivity.this, message, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private final int ADD_TASK_REQUEST = 1;
    private void StartNewActivity(Card myCard){
        Intent intent = new Intent(MainActivity.this, CardActivity.class);
        intent.putExtra("Card", myCard);
        startActivityForResult(intent, ADD_TASK_REQUEST);
    }

}
