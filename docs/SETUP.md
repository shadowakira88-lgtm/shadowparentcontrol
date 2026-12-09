# Setup (sekali sahaja) / One-time setup

Semua dibuat dari telefon pun boleh. / Everything can be done from a phone browser.

## 1. Supabase (percuma / free plan)

Backend kita ialah **Supabase** (Postgres + Auth). Projek sudah disediakan dan URL + kunci *publishable* sudah ada dalam `gradle.properties` (kunci ini memang untuk umum; data dilindungi oleh Row Level Security). Jadi **tiada secret GitHub diperlukan**.

Jadual yang dicipta (semua berawalan `sp_`, supaya boleh berkongsi projek dengan app lain): `sp_families`, `sp_members`, `sp_children`, `sp_ledger`. SQL penuh ada dalam [`supabase/migrations/`](../supabase/migrations).

Hanya satu tetapan pilihan di dashboard Supabase → **Authentication**:

- **Sign In / Providers → Email → Confirm email**: matikan jika tidak mahu sahkan e-mel semasa daftar. Jika dibiarkan hidup, selepas daftar app akan minta anda tekan pautan dalam e-mel dahulu, kemudian log masuk.
- Bila ibu dan ayah dah daftar, boleh matikan **Allow new users to sign up** supaya orang lain tak boleh mencipta akaun.

Telefon anak **tidak perlukan akaun**: ia dipasangkan dengan kod 6 digit dan menyimpan token rahsia sendiri.

### Guna projek Supabase lain (pilihan)

1. Cipta projek, buka **SQL editor**, jalankan dua fail dalam `supabase/migrations/` ikut turutan.
2. Tukar `supabaseUrl` dan `supabaseKey` dalam `gradle.properties` (atau letak env `SUPABASE_URL` / `SUPABASE_KEY` di CI).

## 2. Bina APK

Setiap push ke `main` membina dan menerbitkan release secara automatik. Atau **Actions → Build Shadow Parent Control → Run workflow**.
Bila siap, APK ada di **Releases** (`parent.apk` dan `kid.apk`):

- https://github.com/shadowakira88-lgtm/shadowparentcontrol/releases/latest/download/parent.apk
- https://github.com/shadowakira88-lgtm/shadowparentcontrol/releases/latest/download/kid.apk

## 3. Pasang

- Telefon ibu bapa: pasang `parent.apk`.
- Telefon anak: pasang `kid.apk`.
- Parent: daftar akaun → nama keluarga + PIN → **Tambah anak** → kod 6 digit.
- Kid: masukkan kod → ikut **Sudut ibu bapa → Tetapan perlindungan** (Pentadbir peranti → Bateri → Kebolehcapaian *terakhir*).

### Penting di telefon anak (Android 13 ke atas / Redmi / Xiaomi)

- **Tetapan terhad**: app yang dipasang dari APK (bukan Play Store) tidak dibenarkan menghidupkan Kebolehcapaian pada mulanya. Jika suis kelabu: **Tetapan → App → Shadow Kid → menu ⋮ (kanan atas) → Benarkan tetapan terhad**, kemudian hidupkan semula. (Butang *Buka Maklumat app* ada dalam Sudut ibu bapa.)
- **Redmi / Xiaomi / HyperOS**: hidupkan **Autostart** untuk Shadow Kid, dan **Penjimat bateri → Tiada sekatan**. Kunci app dalam senarai Recent supaya tidak ditutup.
- Selepas pairing, telefon anak ada **sesi ibu bapa 15 minit** supaya semua tetapan di atas boleh disiapkan. Selepas itu Tetapan sentiasa disekat tanpa PIN.

## 4. Kemas kini dalam app

Setiap push ke `main` menerbitkan release baharu `v1.0.<nombor build>`. Dalam app: **Tetapan → Semak kemas kini** (parent) atau **Sudut ibu bapa → Kemas kini** (kid). Android akan minta kebenaran "pasang app tidak dikenali" sekali sahaja.

## 5. (Pilihan) Kunci tandatangan sendiri

Secara lalai kedua-dua app ditandatangani dengan `keystore/shadowparent.jks` (dalam repo, supaya kemas kini sentiasa boleh dipasang atas versi lama). Untuk keselamatan lebih baik, jana keystore sendiri dan letak di secrets: `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`. **Ingat**: menukar kunci bermakna app mesti dinyahpasang dan dipasang semula sekali.
