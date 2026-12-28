package com.manello.piano.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

object Icons {
    private fun icon(name: String, path: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(PathParser().parsePathString(path).toNodes(), fill = SolidColor(Color.White))
        .build()

    val Play = icon("play", "M8 5v14l11-7z")
    val Pause = icon("pause", "M6 5h4v14H6zM14 5h4v14h-4z")
    val Back = icon("back", "M20 11H7.8l5.6-5.6L12 4l-8 8 8 8 1.4-1.4L7.8 13H20z")
    val Restart = icon("restart", "M6 5h2.5v14H6zM20 5v14l-10-7z")
    val Repeat = icon("repeat", "M7 7h10v3l4-4-4-4v3H5v6h2zM17 17H7v-3l-4 4 4 4v-3h12v-6h-2z")
    val Close = icon("close", "M19 6.4L17.6 5 12 10.6 6.4 5 5 6.4 10.6 12 5 17.6 6.4 19 12 13.4 17.6 19 19 17.6 13.4 12z")
    val Delete = icon("delete", "M6 19c0 1.1.9 2 2 2h8c1.1 0 2-.9 2-2V7H6zM19 4h-3.5l-1-1h-5l-1 1H5v2h14z")
    val Next = icon("next", "M8.6 16.6L13.2 12 8.6 7.4 10 6l6 6-6 6z")
    val Plus = icon("plus", "M19 13h-6v6h-2v-6H5v-2h6V5h2v6h6z")
    val Minus = icon("minus", "M5 11h14v2H5z")
    val Undo = icon("undo", "M12.5 8c-2.65 0-5.05 1-6.9 2.6L2 7v9h9l-3.62-3.62C8.77 11.22 10.54 10.5 12.5 10.5c3.54 0 6.55 2.31 7.6 5.5l2.37-.78C21.08 11.03 17.15 8 12.5 8z")
    val Search = icon("search", "M15.5 14h-.8l-.3-.3A6.5 6.5 0 1 0 13.7 14.4l.3.3v.8l5 5 1.5-1.5zM9.5 14a4.5 4.5 0 1 1 0-9 4.5 4.5 0 0 1 0 9z")
    val Open = icon("open", "M20 6h-8l-2-2H4a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h16a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2z")
    val Note = icon("note", "M12 3v10.55A4 4 0 1 0 14 17V7h4V3z")
    val Plug = icon("plug", "M16 7V3h-2v4h-4V3H8v4H6v6l3.500 3.500V21h5v-4.500L18 13V7z")
    val Keys = icon("keys", "M4 4h3v9h2v7H4zM10 13h1V4h2v9h1v7h-4zM17 4h3v16h-5v-7h2z")
    val Photo = icon("photo", "M21 19V5a2 2 0 0 0-2-2H5a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2zM8.5 13.5l2.5 3 3.5-4.5 4.5 6H5z")
    /** A painter's palette, for how things look. */
    val Paint = icon("paint", "M12 3a9 9 0 0 0 0 18c.830 0 1.500-.670 1.500-1.500 0-.390-.150-.740-.390-1.010-.230-.260-.380-.610-.380-.990 0-.830.670-1.500 1.500-1.500H16a5 5 0 0 0 5-5c0-4.420-4.030-8-9-8zM6.500 12a1.500 1.500 0 1 1 0-3 1.500 1.500 0 0 1 0 3zM9.500 8a1.500 1.500 0 1 1 0-3 1.500 1.500 0 0 1 0 3zM14.500 8a1.500 1.500 0 1 1 0-3 1.500 1.500 0 0 1 0 3zM17.500 12a1.500 1.500 0 1 1 0-3 1.500 1.500 0 0 1 0 3z")
    val Film = icon("film", "M17 10.500V7a1 1 0 0 0-1-1H4a1 1 0 0 0-1 1v10a1 1 0 0 0 1 1h12a1 1 0 0 0 1-1v-3.500l4 4v-11z")
    val Stars = icon("stars", "M11 3l1.8 5.2L18 10l-5.2 1.8L11 17l-1.8-5.2L4 10l5.2-1.8zM18 14l.9 2.6 2.6.9-2.6.9L18 21l-.9-2.6-2.6-.9 2.6-.9z")
    val Turn = icon("turn", "M3 5v14h18V5zM5 7h14v10H5zM8 9.5L5.8 12 8 14.5zM16 9.5v5l2.200-2.500z")

    val Star = icon("star", "M12 17.3l6.2 3.700-1.600-7L22 9.200l-7.200-.600L12 2 9.200 8.600 2 9.200l5.500 4.800L5.800 21z")
    val Heart = icon("heart", "M12 21.300l-1.450-1.300C5.400 15.400 2 12.300 2 8.500 2 5.400 4.400 3 7.500 3c1.740 0 3.410.810 4.500 2.090C13.090 3.810 14.760 3 16.500 3 19.600 3 22 5.400 22 8.500c0 3.800-3.400 6.900-8.550 11.500z")
    val HeartLine = icon("heart line", "M16.500 3c-1.740 0-3.410.810-4.500 2.090C10.910 3.810 9.240 3 7.500 3 4.400 3 2 5.400 2 8.500c0 3.800 3.400 6.900 8.550 11.500L12 21.300l1.450-1.300C18.600 15.400 22 12.300 22 8.500 22 5.400 19.600 3 16.500 3zM12.100 18.500l-.1.1-.1-.1C7.100 14.200 4 11.400 4 8.500 4 6.500 5.500 5 7.500 5c1.540 0 3.040.990 3.570 2.360h1.870C13.460 5.990 14.960 5 16.500 5c2 0 3.500 1.500 3.500 3.500 0 2.900-3.100 5.700-7.900 10z")

    /** Sliders, for options. */
    val Look = icon("look", "M3 17v2h6v-2zM3 5v2h10V5zM13 21v-2h8v-2h-8v-2h-2v6zM7 9v2H3v2h4v2h2V9zM21 13v-2H11v2zM15 9h2V7h4V5h-4V3h-2z")
    val Previous = icon("previous", "M15.4 7.4L10.8 12l4.6 4.6L14 18l-6-6 6-6z")
}
