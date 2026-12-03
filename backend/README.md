# Reel Downloader

## Setup
1. Node.js 18+ install karein
2. yt-dlp install karein:  pip install -U yt-dlp   (ya https://github.com/yt-dlp/yt-dlp)
3. Project folder mein:
   npm install
   npm start
4. Browser mein kholein: http://localhost:5000

## Deploy
Railway / Render / VPS par deploy karein. Docker use karein taake yt-dlp install ho sake.
Vercel jaisi serverless platform par yt-dlp nahi chalta.

Note: yt-dlp ko regularly update karte rahein (pip install -U yt-dlp), kyunke platforms apna structure badalte rehte hain.

## Instagram / YouTube masle
1. yt-dlp update:  pip install -U "yt-dlp[default]"
2. ffmpeg install karein (YouTube ki video+audio merge karne ke liye): ffmpeg.org
3. YouTube ke liye naye yt-dlp ko JavaScript runtime (Deno) bhi chahiye: deno.com
4. Instagram login maangta hai. Cookies do tareeqon se de sakte hain:
   - Chrome mein "Get cookies.txt LOCALLY" extension se instagram.com ki cookies export karein,
     file ka naam cookies.txt rakh kar project folder mein daalein, YA
   - COOKIES_BROWSER=chrome npm start   (Windows: $env:COOKIES_BROWSER="chrome"; npm start)
   Tip: is kaam ke liye alag Instagram account use karein, apna main nahi.
