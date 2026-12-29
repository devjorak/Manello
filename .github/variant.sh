# Switches one part of the app off, to find which one breaks the phone.
s=app/src/main/kotlin/com/manello/piano
case "$1" in
  no-unpack) sed -i '/Loaded the first/a if (began > 0) return' $s/AudioEngine.kt;;
  no-hands) sed -i 's/^\( *\)painter?.draw(frame/\1if (false) painter?.draw(frame/' $s/ui/HandsView.kt;;
  no-tiles) sed -i '/^internal fun DrawScope.drawTile(/a if (heat > -1f) return' $s/ui/Tiles.kt;;
  no-ornament) sed -i '/^private fun DrawScope.drawOrnament(/a if (radius > -1f) return' $s/ui/Tiles.kt;;
esac
git diff --stat | cat
