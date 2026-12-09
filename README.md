# Shadow Parent Control

Kawalan masa skrin untuk anak-anak kita. Dua app Android dalam satu repo:

| App | Pakej | Untuk |
|-----|-------|-------|
| **Shadow Parent** (`parent/`) | `com.shadowparent.parent` | telefon ibu bapa |
| **Shadow Kid** (`kid/`) | `com.shadowparent.kid` | telefon anak |
| `core/` | | kod dikongsi: model, Firestore, PIN, bahasa, kemas kini |

## Ciri

- Senarai anak = telefon yang dipasangkan (kod 6 digit).
- Kunci / buka serta-merta dari telefon ibu bapa; atau guna **PIN keluarga** terus di telefon anak (Sudut ibu bapa).
- Beri masa (15/30/60/120 minit atau tersuai), atau **buka sehingga jam tertentu**.
- **Jadual kunci automatik** (solat, tidur) — mengatasi masa yang dibeli.
- **App dibenarkan** — buka separa walaupun telefon dikunci.
- Ekonomi **bintang ⭐ dan permata 💎**: nilai ditetapkan ibu bapa (lalai 1⭐ = 60 minit, 1💎 = 24 jam). Anak tebus sendiri.
- Dapat bintang dari game (ada Latihan Matematik terbina dalam) dan **tugasan** (kemas rumah +20⭐); **denda** (bangun lambat −5⭐). Semua direkod dalam sejarah.
- Bahasa Melayu dan English (tukar dalam app).
- Kemas kini terus dalam app daripada GitHub Releases.
- **KidLink**: app lain boleh beri bintang — lihat [docs/KIDLINK.md](docs/KIDLINK.md).

## Cara guna

Ikut [docs/SETUP.md](docs/SETUP.md) (Firebase + satu GitHub secret). Selepas itu setiap push ke `main` membina dan menerbitkan APK.

## Bagaimana kunci berfungsi

Shadow Kid menggunakan **AccessibilityService** untuk mengetahui app di hadapan. Bila telefon dikunci dan app tidak dibenarkan, anak dihantar ke skrin utama dengan mesej. Settings dan pemasang app sentiasa disekat kecuali dalam *sesi ibu bapa* (selepas PIN), dan **Device Admin** menghalang nyahpasang. Masa dipercayai daripada pelayan (bukan jam telefon), jadi menukar jam tidak membantu.

Had yang jujur: ini bukan mod Device Owner. Anak yang mahir boleh cuba cara lain (contoh: Safe Mode). Parent akan nampak amaran jika perlindungan dimatikan atau telefon tidak melapor.

## Struktur data

Lihat komen di `core/.../Repo.kt` dan peraturan di `firestore.rules`.
