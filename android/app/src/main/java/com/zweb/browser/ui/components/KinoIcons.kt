package com.zweb.browser.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddToHomeScreen
import androidx.compose.material.icons.rounded.AdsClick
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.ChromeReaderMode
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Cookie
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FindInPage
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.FlashlightOff
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.FormatSize
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Screenshot
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SmartDisplay
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * Unified Material Icons Rounded registry for KinoBrowser UI chrome.
 */
object KinoIcons {
    val Shield: ImageVector get() = Icons.Rounded.Shield
    val ShieldCheck: ImageVector get() = Icons.Rounded.VerifiedUser
    val Star: ImageVector get() = Icons.Rounded.StarBorder
    val StarFilled: ImageVector get() = Icons.Rounded.Star
    val Bookmarks: ImageVector get() = Icons.Rounded.Bookmarks
    val Download: ImageVector get() = Icons.Rounded.Download
    val Search: ImageVector get() = Icons.Rounded.Search
    val FindInPage: ImageVector get() = Icons.Rounded.FindInPage
    val Desktop: ImageVector get() = Icons.Rounded.DesktopWindows
    val Incognito: ImageVector get() = Icons.Rounded.VisibilityOff
    val Settings: ImageVector get() = Icons.Rounded.Settings
    val History: ImageVector get() = Icons.Rounded.History
    val Home: ImageVector get() = Icons.Rounded.Home
    val ArrowBack: ImageVector get() = Icons.AutoMirrored.Rounded.ArrowBack
    val ArrowForward: ImageVector get() = Icons.AutoMirrored.Rounded.ArrowForward
    val ChevronLeft: ImageVector get() = Icons.AutoMirrored.Rounded.KeyboardArrowLeft
    val ChevronRight: ImageVector get() = Icons.AutoMirrored.Rounded.KeyboardArrowRight
    val Refresh: ImageVector get() = Icons.Rounded.Refresh
    val Close: ImageVector get() = Icons.Rounded.Close
    val Plus: ImageVector get() = Icons.Rounded.Add
    val MoreVert: ImageVector get() = Icons.Rounded.MoreVert
    val Power: ImageVector get() = Icons.Rounded.PowerSettingsNew
    val Fullscreen: ImageVector get() = Icons.Rounded.Fullscreen
    val Pip: ImageVector get() = Icons.Rounded.PictureInPictureAlt
    val Lock: ImageVector get() = Icons.Rounded.Lock
    val LockOpen: ImageVector get() = Icons.Rounded.LockOpen
    val Fingerprint: ImageVector get() = Icons.Rounded.Fingerprint
    val Ban: ImageVector get() = Icons.Rounded.Block
    val LinkOff: ImageVector get() = Icons.Rounded.LinkOff
    val Globe: ImageVector get() = Icons.Rounded.Public
    val Sliders: ImageVector get() = Icons.Rounded.Tune
    val Trash: ImageVector get() = Icons.Rounded.DeleteSweep
    val CloudUpload: ImageVector get() = Icons.Rounded.CloudUpload
    val Headphones: ImageVector get() = Icons.Rounded.Headphones
    val Smartphone: ImageVector get() = Icons.Rounded.Smartphone
    val Gauge: ImageVector get() = Icons.Rounded.Speed
    val Bolt: ImageVector get() = Icons.Rounded.Bolt
    val Info: ImageVector get() = Icons.Rounded.Info
    val Tv: ImageVector get() = Icons.Rounded.Tv
    val SmartDisplay: ImageVector get() = Icons.Rounded.SmartDisplay
    val TouchApp: ImageVector get() = Icons.Rounded.TouchApp
    val FormatSize: ImageVector get() = Icons.Rounded.FormatSize
    val Palette: ImageVector get() = Icons.Rounded.Palette
    val DarkMode: ImageVector get() = Icons.Rounded.DarkMode
    val Cookie: ImageVector get() = Icons.Rounded.Cookie
    val SystemUpdate: ImageVector get() = Icons.Rounded.SystemUpdate
    val Translate: ImageVector get() = Icons.Rounded.Translate
    val QrCodeScanner: ImageVector get() = Icons.Rounded.QrCodeScanner
    val ReaderMode: ImageVector get() = Icons.Rounded.ChromeReaderMode
    val Code: ImageVector get() = Icons.Rounded.Code
    val Print: ImageVector get() = Icons.Rounded.Print
    val AddToHomeScreen: ImageVector get() = Icons.Rounded.AddToHomeScreen
    val SaveOffline: ImageVector get() = Icons.Rounded.SaveAlt
    val Screenshot: ImageVector get() = Icons.Rounded.Screenshot
    val ElementPicker: ImageVector get() = Icons.Rounded.AdsClick
    val FlashOn: ImageVector get() = Icons.Rounded.FlashlightOn
    val FlashOff: ImageVector get() = Icons.Rounded.FlashlightOff
    val Gallery: ImageVector get() = Icons.Rounded.Image
}
