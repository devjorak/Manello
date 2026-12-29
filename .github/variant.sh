# Switches one part of the app off, to find which one breaks the phone.
s=app/src/main/kotlin/com/manello/piano
case "$1" in
  no-halo) sed -i 's/for (i in 1..3) {/for (i in 1..0) {/' $s/ui/Tiles.kt;;
  halo-over) python3 - <<'P'
p='app/src/main/kotlin/com/manello/piano/ui/Tiles.kt'; s=open(p).read()
a='style = Stroke(w * 0.15f), blendMode = BlendMode.Plus,'; assert a in s
open(p,'w').write(s.replace(a,'style = Stroke(w * 0.15f),'))
P
  ;;
  no-rim) sed -i 's/^    val line = maxOf(1.1/    if (heat > -1f) return\n&/' $s/ui/Tiles.kt;;
  no-heat) sed -i 's/^internal fun DrawScope.drawTile(\(.*\)heat: Float/internal fun DrawScope.drawTile(\1heated: Float/; /^internal fun DrawScope.drawTile(/a val heat = heated * 0f' $s/ui/Tiles.kt;;
  no-edge) sed -i 's/^    val edge = color.copy/    if (heat > -1f) return\n&/' $s/ui/Tiles.kt;;
  no-tiles) sed -i '/^internal fun DrawScope.drawTile(/a if (heat > -1f) return' $s/ui/Tiles.kt;;
esac
git diff -U0 -- app | cat
