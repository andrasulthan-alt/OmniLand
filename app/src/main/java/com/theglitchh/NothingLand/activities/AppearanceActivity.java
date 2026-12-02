package com.theglitchh.NothingLand.activities;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.util.Log;
import android.view.MenuItem;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.theglitchh.NothingLand.R;
import com.theglitchh.NothingLand.core.ColorCore;
import com.theglitchh.NothingLand.utils.BoundedImage;
import com.google.android.material.snackbar.Snackbar;
import com.google.android.material.textfield.TextInputLayout;

import java.util.Objects;

public class AppearanceActivity extends AppCompatActivity {
    /**
     * Eight hex digits for the text field. Integer.toHexString dropped leading zeros,
     * so a colour with a low alpha came back as an invalid value on the next save.
     */
    private String intToHex(int i) {
        String hex = ColorCore.toHex(i);
        return hex.startsWith("#") ? hex.substring(1) : hex;
    }

    /** "#" + the typed text, without a "#" the user typed themselves. */
    private static String typedHex(TextInputLayout t) {
        String s = String.valueOf(Objects.requireNonNull(t.getEditText()).getText()).trim();
        while (s.startsWith("#")) s = s.substring(1);
        return "#" + s;
    }

    @SuppressLint("RestrictedApi")
    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {

        super.onCreate(savedInstanceState);
        setContentView(R.layout.appearence_layout);

        setSupportActionBar(findViewById(R.id.toolbar));
        Objects.requireNonNull(getSupportActionBar()).setDefaultDisplayHomeAsUpEnabled(true);
        selectedImageView = findViewById(R.id.selected_image_view);
        Button selectImageBtn = findViewById(R.id.select_image_btn);


        SharedPreferences sharedPreferences = getSharedPreferences(getPackageName(), MODE_PRIVATE);
        String imagePath = sharedPreferences.getString("background_image_uri", null);
        if (imagePath != null) {
            selectedImageUri = Uri.parse(imagePath);
            showPreview(selectedImageUri);
            selectedImageView.setVisibility(View.VISIBLE);
        }else {
            selectedImageUri = null; // ← add this to be explicit
            selectedImageView.setVisibility(View.GONE);
        }
        // The system picker needs no permission; the picked image is copied into the app.
        selectImageBtn.setOnClickListener(v -> openImagePicker());
        findViewById(R.id.resetbtn2).setOnClickListener(v -> {
            if (selectedImageUri != null && "content".equals(selectedImageUri.getScheme())) {
                try {
                    getContentResolver().releasePersistableUriPermission(selectedImageUri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (SecurityException ignored) {
                    // No lasting permission was held for it.
                }
            }
            deleteCopiedImages(null);
            // Clear the selected image view
            selectedImageUri = null;
            selectedImageView.setVisibility(View.GONE);
            showPreview(null);

            // Remove the background image URI from SharedPreferences
            sharedPreferences.edit().remove("background_image_uri").apply();

            // Broadcast the reset event
            Intent intent = new Intent(getPackageName() + ".COLOR_CHANGED");
            intent.putExtra("color", sharedPreferences.getInt("color", Color.BLACK));
            intent.putExtra("Allaccent_color", sharedPreferences.getInt("Allaccent_color", getColor(R.color.md_theme_dark_inversePrimary)));
            intent.putExtra("background_image_uri", (String) null);  // Indicate that the image was cleared

            com.theglitchh.NothingLand.utils.Broadcasts.send(this, intent);

            // Optionally, you can show a Snackbar for feedback
            Snackbar.make(findViewById(R.id.resetbtn2), "Background image reset", Snackbar.LENGTH_SHORT).show();
        });



        TextInputLayout t = findViewById(R.id.textField);
        TextInputLayout t2 = findViewById(R.id.textField2);

        Objects.requireNonNull(t.getEditText()).setText(intToHex(sharedPreferences.getInt("color", getColor(R.color.black))));
        Objects.requireNonNull(t2.getEditText()).setText(intToHex(sharedPreferences.getInt("Allaccent_color", getColor(R.color.md_theme_dark_inversePrimary))));
        String uriString = sharedPreferences.getString("background_image_uri", null);
        if (uriString != null) {
            selectedImageUri = Uri.parse(uriString);
        } else {
            selectedImageUri = null;
        }
        findViewById(R.id.apply_btn).setOnClickListener(l -> {
            String value = null;
            String AllaccentColorValue = null;
            if (Objects.requireNonNull(t.getEditText()).getText() != null && Objects.requireNonNull(t2.getEditText()).getText() != null)
                value = typedHex(t);
            AllaccentColorValue = typedHex(t2);
            if (!isValidColor(AllaccentColorValue)) {
                t2.setErrorEnabled(true);
                t2.setError("Please provide a valid hexadecimal value");
                return;
            }
            t2.setError(null);
            t2.setErrorEnabled(false);
            if (value != null) {
                if (isValidColor(value)) {

                    t.setError(null);
                    t.setErrorEnabled(false);
                    try {
                        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                        imm.hideSoftInputFromWindow(findViewById(R.id.textField).getWindowToken(), 0);
                    } catch (Exception ignored) {
                    }
                    try {
                        Integer parsed = ColorCore.parse(value);
                        Integer parsedAccent = ColorCore.parse(AllaccentColorValue);
                        if (parsed == null || parsedAccent == null) throw new IllegalArgumentException(value);
                        int color = parsed;
                        int AllaccentColor = parsedAccent;
                        sharedPreferences.edit().putInt("color", color).putInt("Allaccent_color", AllaccentColor).apply();
                        boolean materialYou = sharedPreferences.getBoolean("wallpaper_color", false);
                        Snackbar.make(this, findViewById(R.id.textField), materialYou
                                ? "Saved. Material You colours are on, so the island keeps your wallpaper colour"
                                : "Successfully updated color", Snackbar.LENGTH_LONG).show();
                        Intent intent = new Intent(getPackageName() + ".COLOR_CHANGED");
                        intent.putExtra("color", color);
                        intent.putExtra("Allaccent_color", AllaccentColor);

                        if (selectedImageUri != null) {
                            intent.putExtra("background_image_uri", selectedImageUri.toString());

                        }
                        com.theglitchh.NothingLand.utils.Broadcasts.send(this, intent);
                    } catch (Exception e) {
                        t.setErrorEnabled(true);
                        t.setError("Invalid hexadecimal value");
                    }
                } else {
                    t.setErrorEnabled(true);
                    t.setError("Please provide a valid hexadecimal value");
                }

            } else {
                t.setErrorEnabled(true);
                t.setError("Please provide a hexadecimal value");
            }
        });

    }
    public static final int IMAGE_PICK_CODE = 1001;
    public static final String READ_MEDIA_IMAGES = "android.permission.READ_MEDIA_IMAGES";
    public static final int PERMISSION_REQUEST_CODE = 101; // Define the request code
    private Uri selectedImageUri;
    private ImageView selectedImageView;
    /** #RRGGBB or #AARRGGBB (checked by the core). */
    private boolean isValidColor(String value) {
        return ColorCore.isValidHex(value);
    }
    /** Copies the picked image into app storage; both OmniLand processes can read it. */
    @Nullable
    /** Longest side of the saved background copy: plenty for the island, small in memory. */
    private static final int MAX_IMAGE_SIDE = 1080;

    /**
     * Saves a resized, upright copy of the picked picture. Copying the original
     * byte for byte kept 50+ MP photos, which the island couldn't load.
     */
    private Uri copyImageIntoApp(Uri source) {
        Bitmap bmp = BoundedImage.decode(getContentResolver(), source, MAX_IMAGE_SIDE);
        if (bmp == null) return null;
        // PNG keeps transparency; photos go to JPEG to stay small.
        boolean png = bmp.hasAlpha();
        java.io.File file = new java.io.File(getFilesDir(),
                "island_bg_" + System.currentTimeMillis() + (png ? ".png" : ".jpg"));
        try (java.io.OutputStream out = new java.io.FileOutputStream(file)) {
            if (!bmp.compress(png ? Bitmap.CompressFormat.PNG : Bitmap.CompressFormat.JPEG, png ? 100 : 90, out)) {
                throw new java.io.IOException("compress failed");
            }
        } catch (Throwable e) {
            Log.w("AppearanceActivity", "Could not save image", e);
            //noinspection ResultOfMethodCallIgnored
            file.delete();
            return null;
        } finally {
            bmp.recycle();
        }
        deleteCopiedImages(file);
        return Uri.fromFile(file);
    }

    /** Preview of the chosen picture, loaded at a bounded size (older copies can be huge). */
    private void showPreview(@Nullable Uri uri) {
        if (uri == null) {
            selectedImageView.setImageDrawable(null);
            return;
        }
        Bitmap bmp = BoundedImage.decode(getContentResolver(), uri, MAX_IMAGE_SIDE);
        selectedImageView.setImageBitmap(bmp);
    }

    /** Removes earlier copied background images (all of them when keep is null). */
    private void deleteCopiedImages(@Nullable java.io.File keep) {
        java.io.File[] old = getFilesDir().listFiles((dir, name) -> name.startsWith("island_bg_"));
        if (old == null) return;
        for (java.io.File f : old) {
            //noinspection ResultOfMethodCallIgnored
            if (keep == null || !f.equals(keep)) f.delete();
        }
    }

    private void openImagePicker() {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.setType("image/*"); // Filter for image files
        intent.addCategory(Intent.CATEGORY_OPENABLE); // Makes it openable with the file manager
        startActivityForResult(intent, IMAGE_PICK_CODE); // Start activity for result
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == IMAGE_PICK_CODE && resultCode == RESULT_OK && data != null && data.getData() != null) {
            // Keep our own copy: the picker's permission ends when this screen closes or
            // the phone restarts, and the island would lose the picture.
            // Copy off the main thread: cloud pickers can take a while to deliver the file.
            final Uri source = data.getData();
            new Thread(() -> {
                Uri copied = copyImageIntoApp(source);
                runOnUiThread(() -> {
                    if (isFinishing()) return;
                    if (copied == null) {
                        Snackbar.make(findViewById(R.id.select_image_btn), "Couldn't read that image", Snackbar.LENGTH_SHORT).show();
                        return;
                    }
                    applyPickedImage(copied);
                });
            }).start();
        }
    }

    private void applyPickedImage(Uri copied) {
        {
            selectedImageUri = copied;
            Log.d("AppearanceActivity", "Image selected: " + selectedImageUri);

            selectedImageView.setVisibility(View.VISIBLE);
            showPreview(selectedImageUri);

            // Store the URI string
            getSharedPreferences(getPackageName(), MODE_PRIVATE)
                    .edit()
                    .putString("background_image_uri", selectedImageUri.toString())
                    .apply();

            // Broadcast the image update
            Intent intent = new Intent(getPackageName() + ".COLOR_CHANGED"); // Or use a dedicated IMAGE_CHANGED if preferred
            intent.putExtra("background_image_uri", selectedImageUri.toString());

// Optional: You can also include current color values if you want full state broadcast
            SharedPreferences sharedPreferences = getSharedPreferences(getPackageName(), MODE_PRIVATE);
            intent.putExtra("color", sharedPreferences.getInt("color", Color.BLACK));
            intent.putExtra("Allaccent_color", sharedPreferences.getInt("Allaccent_color", getColor(R.color.md_theme_dark_inversePrimary)));

            com.theglitchh.NothingLand.utils.Broadcasts.send(this, intent);


        }
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        if (item.getItemId() == android.R.id.home) finish();
        return super.onOptionsItemSelected(item);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == IMAGE_PICK_CODE) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                // Permission granted, open image picker
                openImagePicker();
            } else {
                Snackbar.make(findViewById(R.id.select_image_btn), "Permission denied", Snackbar.LENGTH_SHORT).show();
            }
        }
    }
}
