# Shohoz Print — সম্পূর্ণ সেটআপ গাইড

এই প্রজেক্টে দুটো অংশ আছে:
1. **`shohoz_print/app`** — Android অ্যাপ (Kotlin), যেটা agents.shohoz.com লোড করে এবং টিকিটের PDF প্রিন্ট সার্ভারে পাঠায়।
2. **`shohoz_print/termux`** — `print_server.py`, যেটা আপনার ফোনেই Termux অ্যাপের ভেতরে চলবে এবং CUPS + captdriver ব্যবহার করে আসল USB প্রিন্টিং করবে।

⚠️ **সততার সাথে জানিয়ে রাখা জরুরি:** নিচের ৩ ও ৪ নম্বর ধাপ (captdriver কম্পাইল করা এবং LBP6320-এ কাজ করা কিনা) officially টেস্টেড/গ্যারান্টিড না। এটা experimental। প্রতিটা ধাপে সমস্যা হলে ঠিক কোথায় আটকাচ্ছে বোঝা যাবে এমনভাবে ধাপগুলো সাজানো হয়েছে।

---

## ধাপ ১: Android অ্যাপ বিল্ড করা

আমি এখানে সরাসরি `.apk` ফাইল কম্পাইল করে দিতে পারছি না (এই এনভায়রনমেন্টে Android SDK/Gradle/Google-এর সার্ভার অ্যাক্সেস নেই)। তাই:

1. আপনার কম্পিউটারে **Android Studio** ইনস্টল করুন (বিনামূল্যে, developer.android.com থেকে)।
2. `shohoz_print` ফোল্ডারটা Android Studio দিয়ে "Open" করুন।
3. Gradle sync হতে দিন (প্রথমবার একটু সময় নেবে)।
4. `Build > Build Bundle(s) / APK(s) > Build APK(s)` — এতে `app-debug.apk` তৈরি হবে।
5. সেই APK ফোনে কপি করে ইনস্টল করুন (Settings-এ "Unknown apps install" অনুমতি দিতে হতে পারে)।

> চাইলে আমাকে বলবেন — আমি প্রতিটা ফাইল দেখিয়ে দিতে পারি যাতে আপনি নিজে Android Studio ছাড়াই command-line দিয়ে (gradle wrapper + Android SDK command-line tools দিয়ে) বিল্ড করতে পারেন। সেটা একটু জটিল কিন্তু সম্ভব।

---

## ধাপ ২: Termux ইনস্টল করা

⚠️ Play Store-এর Termux আর মেইনটেইন হয় না। **F-Droid** থেকে ইনস্টল করুন:
- F-Droid অ্যাপ ইনস্টল করুন: https://f-droid.org
- এর ভেতর থেকে **Termux** এবং **Termux:API** দুটোই ইনস্টল করুন।

Termux খুলে প্রথমে:
```bash
termux-setup-storage
pkg update && pkg upgrade -y
pkg install python cups git clang make libusb -y
```

---

## ধাপ ৩: USB প্রিন্টার অ্যাক্সেস (termux-usb)

প্রিন্টার USB OTG ক্যাবল দিয়ে ফোনে লাগান। তারপর Termux-এ:
```bash
termux-usb -l
```
এটা কানেক্টেড USB ডিভাইসের লিস্ট দেখাবে (যেমন `/dev/bus/usb/001/002`)। Canon-এর USB ডিভাইসটা চিনতে পারবেন vendor ID `04a9` দিয়ে। প্রথমবার চালালে Android একটা permission popup দেখাবে — allow করে দিন।

---

## ধাপ ৪: captdriver + CUPS সেটআপ (মূল অনিশ্চিত অংশ)

```bash
git clone https://github.com/mounaiban/captdriver.git
cd captdriver
```

এখান থেকে driver কম্পাইল ও CUPS-এ backend/filter হিসেবে বসানো লাগবে। Termux-এ CUPS পুরোপুরি স্ট্যান্ডার্ড Linux-এর মতো আচরণ নাও করতে পারে (systemd না থাকা, sandbox permission ইত্যাদির কারণে)। এই অংশে আটকালে আমাকে exact error message দেখান — আমি সেই অনুযায়ী ফিক্স সাজেস্ট করব।

CUPS চালু করা ও প্রিন্টার অ্যাড করা:
```bash
cupsd
lpadmin -p shohoz_printer -E -v usb://Canon/LBP6320 -P <captdriver-এর PPD ফাইলের পাথ>
```
(PPD ফাইলটা captdriver রিপোজিটরির `ppd/` ফোল্ডারে থাকা LBP6300/6018 সিরিজের PPD দিয়ে শুরু করা যেতে পারে, যেহেতু LBP6320 আলাদাভাবে তালিকাভুক্ত নয়)।

টেস্ট প্রিন্ট:
```bash
lp -d shohoz_printer কোনো_একটা.pdf
```

---

## ধাপ ৫: প্রিন্ট সার্ভার চালানো

```bash
cd shohoz_print/termux
python print_server.py
```
এটা চালু থাকা অবস্থায় Shohoz Print অ্যাপ থেকে প্রিন্ট পাঠানো যাবে। ফোন স্লিপ হয়ে গেলে Termux বন্ধ হয়ে যেতে পারে — তাই:
```bash
termux-wake-lock
```
চালিয়ে রাখুন, এবং Termux অ্যাপটাকে ব্যাকগ্রাউন্ডে চলতে দেওয়ার জন্য ফোনের Battery Optimization থেকে Termux-কে "No restriction" করে দিন।

(ঐচ্ছিক) প্রতিবার ফোন রিস্টার্টে অটো-স্টার্ট করতে **Termux:Boot** অ্যাপ (F-Droid) ইনস্টল করে `~/.termux/boot/start-print-server.sh` স্ক্রিপ্ট বানানো যায়।

---

## ব্যবহার

1. Shohoz Print অ্যাপ খুলুন → agents.shohoz.com-এ লগইন করুন → টিকিট কনফার্ম করুন।
2. সাইটে "Download/Print Ticket" লিংকে ক্লিক করলে অ্যাপ automatic PDF ধরে প্রিন্ট সার্ভারে পাঠিয়ে দেবে।
3. অথবা "PDF বেছে প্রিন্ট করুন" বাটন দিয়ে যেকোনো সেভ করা PDF সরাসরি প্রিন্ট করতে পারবেন।
4. "প্রিন্টার চেক" বাটন দিয়ে Termux সার্ভার ও প্রিন্টার রিচেবল কিনা যাচাই করতে পারবেন।

---

## কোথায় আটকাতে পারেন ও কী করবেন

| সমস্যা | কী করবেন |
|---|---|
| `termux-usb -l` কিছু দেখাচ্ছে না | ক্যাবল/OTG এডাপ্টার পরিবর্তন করুন, প্রিন্টার চালু আছে কিনা দেখুন |
| captdriver কম্পাইল এরর | exact error আমাকে পাঠান |
| CUPS চালু হচ্ছে না Termux-এ | `cupsd -f` দিয়ে foreground-এ চালিয়ে লগ দেখুন |
| অ্যাপ থেকে "প্রিন্ট সার্ভারে পৌঁছানো যায়নি" | Termux-এ `python print_server.py` চলছে কিনা, এবং ফোন লক/স্লিপ হয়ে যায়নি কিনা দেখুন |
| প্রিন্ট জব যাচ্ছে কিন্তু প্রিন্টার কিছু করছে না/আটকে যাচ্ছে | এটাই CAPT protocol এর সবচেয়ে পরিচিত সমস্যা — ছোট, সাধারণ (কম গ্রাফিক্স) PDF দিয়ে টেস্ট করুন প্রথমে |
