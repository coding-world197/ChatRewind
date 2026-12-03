const express = require("express");
const rateLimit = require("express-rate-limit");
const { execFile } = require("child_process");
const fs = require("fs");
const os = require("os");
const path = require("path");

const app = express();
app.use(express.json());
app.use(express.static(path.join(__dirname, "public")));
app.use("/api", rateLimit({ windowMs: 60_000, max: 20 }));

// Instagram/YouTube ke liye login cookies (neeche README dekhein)
//  - cookies.txt file is folder mein rakhein, YA
//  - COOKIES_BROWSER=chrome (ya firefox, edge) set karein
function baseArgs() {
  const a = ["--no-playlist", "--no-warnings"];
  const f = path.join(__dirname, "cookies.txt");
  if (fs.existsSync(f)) a.push("--cookies", f);
  else if (process.env.COOKIES_BROWSER) a.push("--cookies-from-browser", process.env.COOKIES_BROWSER);
  return a;
}

const ALLOWED = ["instagram.com", "facebook.com", "fb.watch", "tiktok.com", "youtube.com", "youtu.be"];
function validUrl(u) {
  try {
    const x = new URL(u);
    if (!["http:", "https:"].includes(x.protocol)) return false;
    return ALLOWED.some(h => x.hostname === h || x.hostname.endsWith("." + h));
  } catch { return false; }
}

function friendly(stderr = "") {
  const s = stderr.toLowerCase();
  if (s.includes("login") || s.includes("cookies") || s.includes("rate-limit") || s.includes("not available"))
    return "Instagram login maang raha hai. cookies.txt add karein (README dekhein).";
  if (s.includes("sign in") || s.includes("bot"))
    return "YouTube ne server ko bot samjha. cookies.txt add karein aur yt-dlp update karein.";
  if (s.includes("ffmpeg")) return "ffmpeg install nahi hai.";
  if (s.includes("private")) return "Yeh video private hai.";
  return "Video nahi mili. Terminal mein asal error dekhein.";
}

app.post("/api/info", (req, res) => {
  const { url } = req.body || {};
  if (!validUrl(url)) return res.status(400).json({ error: "Sahi link daalein." });

  execFile("yt-dlp", [...baseArgs(), "-J", url],
    { maxBuffer: 30 * 1024 * 1024, timeout: 60000 }, (err, out, stderr) => {
      if (err) {
        console.error("INFO ERROR:", stderr || err.message);
        return res.status(422).json({ error: friendly(stderr) });
      }
      const d = JSON.parse(out);
      res.json({ title: d.title || "video", thumbnail: d.thumbnail, duration: d.duration, uploader: d.uploader });
    });
});

// Pehle poori file temp folder mein download hoti hai (taake size/error pata ho), phir user ko jati hai
app.get("/api/download", (req, res) => {
  const { url } = req.query;
  if (!validUrl(url)) return res.status(400).send("Invalid URL");

  const dir = fs.mkdtempSync(path.join(os.tmpdir(), "dl-"));
  const cleanup = () => fs.rm(dir, { recursive: true, force: true }, () => {});

  execFile("yt-dlp", [
    ...baseArgs(),
    "-f", "bv*[ext=mp4]+ba[ext=m4a]/b[ext=mp4]/bv*+ba/b",
    "--merge-output-format", "mp4",
    "--no-simulate", "--print", "after_move:filepath",
    "-o", path.join(dir, "%(id)s.%(ext)s"),
    url,
  ], { timeout: 300000, maxBuffer: 10 * 1024 * 1024 }, (err, stdout, stderr) => {
    const file = (stdout || "").trim().split("\n").pop();
    if (err || !file || !fs.existsSync(file) || fs.statSync(file).size === 0) {
      console.error("DOWNLOAD ERROR:", stderr || err?.message);
      cleanup();
      return res.status(422).send(friendly(stderr));
    }
    res.download(file, "video.mp4", cleanup);
  });
});

const PORT = process.env.PORT || 5000;
app.listen(PORT, () => console.log("Server chal raha hai: http://localhost:" + PORT));
