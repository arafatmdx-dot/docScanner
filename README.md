# docScanner

CamScanner-এর মতো ব্যক্তিগত ডকুমেন্ট স্ক্যানার অ্যাপ (Android 8.0+)। Created by Arafat.

## ফিচার
- **Scan**: ক্যামেরা দিয়ে স্ক্যান, কোণা নিজে থেকে ধরা, ক্রপ, রোটেট, দাগ/ছায়া মোছা, একসাথে অনেক পাতা (Google ML Kit)
- **Photos / Import PDF**: গ্যালারির ছবি বা পুরনো PDF এনে ডকুমেন্ট বানানো; অন্য অ্যাপ থেকে Share করেও আনা যায়
- **Filter**: Original, Magic Color, Lighten, Grayscale, Black & White, B&W Soft (এক পাতায় বা সব পাতায়)
- **পাতা এডিট**: পাতা যোগ, রোটেট, আগে-পরে সরানো, ডিলিট
- **Sign**: আঙুলে সই করে পাতায় বসানো (শেষ সই মনে রাখে)
- **OCR**: ছবি থেকে লেখা বের করা, কপি/শেয়ার (ইংরেজি অক্ষর)
- **PDF**: A4 বা আসল সাইজ, Low/Medium/High কোয়ালিটি, ওয়াটারমার্ক; Share বা Downloads/docScanner-এ সেভ
- **JPG**: ছবি হিসেবে শেয়ার বা Gallery-তে (Pictures/docScanner) সেভ
- **QR/Barcode স্ক্যানার**, নাম ও ভেতরের লেখা দিয়ে সার্চ, সাজানো (Newest/Oldest/Name)

## APK বানানো (GitHub দিয়ে)
1. GitHub-এ নতুন repo বানাও, যেমন `docScanner`
2. এই ফোল্ডারের সব ফাইল (`.github` ফোল্ডারসহ) repo-তে আপলোড করো
3. **Actions** ট্যাবে "Build docScanner APK" চলবে (না চললে **Run workflow** চাপো)
4. সবুজ টিক হলে রানটা খুলে নিচে **Artifacts → docScanner-apk** ডাউনলোড করো, zip খুলে APK ইনস্টল করো

ফোনে Google Play services থাকতে হবে (স্ক্যানার, OCR আর QR এর জন্য)। প্রথমবার স্ক্যান খুললে Google ছোট একটা মডিউল নামাতে পারে, তাই ইন্টারনেট রাখো।
