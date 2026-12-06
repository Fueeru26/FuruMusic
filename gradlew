#!/bin/sh
# gradlew sederhana TANPA gradle-wrapper.jar.
# Urutan: (1) Gradle 8.2 hasil unduhan sebelumnya, (2) gradle sistem yang versinya >= 8.2,
# (3) unduh Gradle 8.2 sekali (~130 MB) lalu pakai.
GRADLE_VERSION="8.2"
APP_HOME=$(cd "$(dirname "$0")" && pwd -P)
BASE="${GRADLE_USER_HOME:-$HOME/.gradle}/furu-dist"
DIST="$BASE/gradle-$GRADLE_VERSION"

cd "$APP_HOME" || exit 1

# --- Pilih JDK 17+ (dibutuhkan Android Gradle Plugin 8.2) ---
jmajor() {
  ver=$("$1" -version 2>&1 | sed -n 's/.*version "\([^"]*\)".*/\1/p' | head -n 1)
  a=${ver%%.*}
  if [ -z "$a" ]; then echo 0; return; fi
  if [ "$a" = "1" ]; then b=${ver#1.}; echo "${b%%.*}"; else echo "$a"; fi
}
JDK_DIR=""
try_jdk() {
  if [ -z "$JDK_DIR" ] && [ -x "$1/bin/java" ]; then
    m=$(jmajor "$1/bin/java")
    if [ "$m" -ge 17 ] 2>/dev/null; then JDK_DIR="$1"; fi
  fi
}
[ -n "$JAVA_HOME" ] && try_jdk "$JAVA_HOME"
if [ -z "$JDK_DIR" ] && command -v java >/dev/null 2>&1; then
  jb=$(command -v java)
  jr=$(readlink -f "$jb" 2>/dev/null || echo "$jb")
  try_jdk "$(dirname "$(dirname "$jr")")"
fi
for d in /usr/lib/jvm/* "$HOME"/.jdks/* /opt/jdk* /opt/java/* /opt/openjdk*; do
  try_jdk "$d"
done
if [ -z "$JDK_DIR" ]; then
  cur="tidak ditemukan"
  if command -v java >/dev/null 2>&1; then cur="Java $(jmajor "$(command -v java)")"; fi
  echo "GAGAL: proyek ini butuh JDK 17 (terdeteksi: $cur)."
  echo "Pasang JDK 17, mis.:  apt install openjdk-17-jdk"
  echo "lalu jalankan build lagi."
  exit 1
fi
export JAVA_HOME="$JDK_DIR"
export PATH="$JAVA_HOME/bin:$PATH"
echo "Memakai JDK: $JAVA_HOME"

if [ -x "$DIST/bin/gradle" ]; then
  exec "$DIST/bin/gradle" "$@"
fi

if command -v gradle >/dev/null 2>&1; then
  v=$(gradle --version 2>/dev/null | sed -n 's/^Gradle \([0-9]*\)\.\([0-9]*\).*/\1 \2/p' | head -n 1)
  major=${v% *}
  minor=${v#* }
  if [ -n "$major" ]; then
    if [ "$major" -gt 8 ] || { [ "$major" -eq 8 ] && [ "$minor" -ge 2 ]; }; then
      exec gradle "$@"
    fi
  fi
fi

mkdir -p "$BASE" || exit 1
ZIP="$BASE/gradle-$GRADLE_VERSION-bin.zip"
URL="https://services.gradle.org/distributions/gradle-$GRADLE_VERSION-bin.zip"

echo "Mengunduh Gradle $GRADLE_VERSION (sekali saja)..."
if command -v curl >/dev/null 2>&1; then
  curl -fL -o "$ZIP" "$URL" || { echo "Gagal mengunduh Gradle"; rm -f "$ZIP"; exit 1; }
elif command -v wget >/dev/null 2>&1; then
  wget -O "$ZIP" "$URL" || { echo "Gagal mengunduh Gradle"; rm -f "$ZIP"; exit 1; }
else
  echo "Butuh curl atau wget untuk mengunduh Gradle."
  exit 1
fi

echo "Mengekstrak Gradle..."
if command -v unzip >/dev/null 2>&1; then
  (cd "$BASE" && unzip -q -o "$ZIP") || exit 1
elif command -v python3 >/dev/null 2>&1; then
  (cd "$BASE" && python3 -c "import zipfile,sys; zipfile.ZipFile(sys.argv[1]).extractall('.')" "$ZIP") || exit 1
elif command -v jar >/dev/null 2>&1; then
  (cd "$BASE" && jar xf "$ZIP") || exit 1
else
  echo "Butuh unzip, python3, atau jar untuk mengekstrak."
  exit 1
fi
rm -f "$ZIP"
chmod +x "$DIST/bin/gradle" 2>/dev/null

exec "$DIST/bin/gradle" "$@"
