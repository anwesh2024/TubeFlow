# TubeFlow — YouTube 4K & MP3 Downloader (WebApp-Style Android APK)

TubeFlow হলো একটি আধুনিক **WebApp-স্টাইল Android অ্যাপ**, যেটি **GitHub Actions** থেকে স্বয়ংক্রিয়ভাবে `.apk` তৈরি করে দেয়।

## মূল ফিচারসমূহ
- **4K পর্যন্ত ভিডিও ডাউনলোড:** `2160p (4K)`, `1440p (2K)`, `1080p`, `720p`, `480p`, `360p` (FFmpeg দিয়ে অডিও+ভিডিও মার্জ)।
- **MP3 অডিও ডাউনলোড:** `320kbps`, `192kbps`, `128kbps` (থাম্বনেইল ও ID3 ট্যাগসহ)।
- **ইন-অ্যাপ YouTube ব্রাউজার ও প্লেয়ার:** অ্যাপের ভেতরেই YouTube দেখে ফ্লোটিং **Download** বাটনে ক্লিক করে সরাসরি ডাউনলোড।
- **মডার্ন অ্যানিমেটেড প্রগ্রেস বার:** শিমার অ্যানিমেশন, রিয়েল-টাইম `%`, স্পিড, সাইজ, ETA ও স্টেজ ব্যাজ।
- **Custom Storage Folder:** ফোনের **Internal Storage** অথবা **External SD Card / Memory Card**-এর যেকোনো নির্দিষ্ট ফোল্ডার সিলেক্ট করুন।
- **বাংলা ও English টগল:** এক ক্লিকেই ভাষা পরিবর্তন।
- **YouTube আপডেট ফিড ও কুকি সাপোর্ট:** লগইন ছাড়াই চ্যানেলের RSS আপডেট, আর কুকি যুক্ত করলে সাবস্ক্রিপশন ফিড।

---

## GitHub Actions থেকে APK ডাউনলোড করবেন কীভাবে (সবচেয়ে সহজ গাইড)

1. GitHub-এ একটি নতুন Repository তৈরি করুন (যেমন: `TubeFlow`)।
2. এই ফোল্ডারের সব ফাইল (`.github` ফোল্ডারসহ!) GitHub রিপোজিটরিতে Push করুন:
   ```bash
   git init
   git add .
   git commit -m "Initial TubeFlow app"
   git branch -M main
   git remote add origin https://github.com/YOUR_USERNAME/TubeFlow.git
   git push -u origin main
   ```
3. GitHub রিপোজিটরি পেইজের উপরে **`Actions`** ট্যাবে ক্লিক করুন।
4. **`Build TubeFlow APK`** ওয়ার্কফ্লোটি চলতে দেখবেন (প্রায় ৩–৫ মিনিট লাগবে)।
5. সবুজ টিক চিহ্ন (✓) এলে রানটিতে ক্লিক করুন → নিচে **`Artifacts`** সেকশন থেকে:
   - **`TubeFlow-Android-arm64`** (প্রায় সব আধুনিক ফোনের জন্য — এটাই ডাউনলোড করুন!)
   - **`TubeFlow-Android-armv7`** (পুরনো ৩২-বিট ফোনের জন্য)
6. ডাউনলোড হওয়া `.zip` আনজিপ করে ভেতরের `.apk` ফাইলটি ফোনে ইনস্টল করুন।

---

## Gmail / YouTube লগইন নোট
Google সরাসরি অ্যাপের embedded WebView-এর ভেতরে লগইন ব্লক করে (`Error 403: disallowed_useragent`)।
তাই সবচেয়ে সহজ ও ঝামেলাহীন উপায় হিসেবে অ্যাপে ২টি ব্যবস্থা রাখা হয়েছে:
1. **লগইন ছাড়াই:** **Updates** ট্যাবে যেকোনো YouTube চ্যানেল (`@handle` বা URL) যোগ করলে সাথে সাথে লেটেস্ট ভিডিও আপডেট পাবেন এবং যেকোনো পাবলিক ভিডিও 4K/MP3 ডাউনলোড করতে পারবেন।
2. **Gmail অ্যাকাউন্ট সাবস্ক্রিপশনের জন্য:** Chrome/Kiwi/Firefox ব্রাউজারে YouTube লগইন করে `cookies.txt` বা JSON এক্সপোর্ট করে **Settings → কুকি যুক্ত করুন** অপশনে পেস্ট বা ফাইল সিলেক্ট করুন। কুকি আপনার ফোনেই Android Keystore (AES-GCM) দিয়ে এনক্রিপ্ট করে নিরাপদভাবে রাখা হয়।

---

## License & Credits
- Built with [`youtubedl-android`](https://github.com/yausername/youtubedl-android) (`yt-dlp` + Python + QuickJS + FFmpeg 7.1.1), licensed under **GPL-3.0**.
- শুধুমাত্র ব্যক্তিগত ও অনুমোদিত কন্টেন্ট ডাউনলোডের জন্য ব্যবহার করুন।
