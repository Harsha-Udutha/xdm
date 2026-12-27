package xdm.app.utils.mac

import xdm.app.AppContext.app
import xdm.app.I8N
import xdm.app.utils.AppExit
import xdm.app.utils.win.Ffm
import xdm.core.util.Logger
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.MemoryLayout
import java.lang.foreign.MemorySegment
import java.lang.foreign.SymbolLookup
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_DOUBLE
import java.lang.foreign.ValueLayout.JAVA_INT
import java.lang.foreign.ValueLayout.JAVA_LONG
import javax.imageio.ImageIO
import javax.swing.SwingUtilities

/**
 * Native macOS status item with Restore Window and Exit actions.
 * Menu presentation and dismissal are managed by AppKit.
 * Application actions are dispatched to the Swing EDT.
 */
internal object MacTrayMenu {

    private val nil = MemorySegment.NULL

    private val sizeLayout = MemoryLayout.structLayout(
        JAVA_DOUBLE, JAVA_DOUBLE
    )

    private data class Installation(
        val png: ByteArray,
        val restoreLabel: String,
        val exitLabel: String
    )

    @Volatile
    private var pending: Installation? = null

    @Volatile
    private var installed = false

    private var statusItem = nil
    private var menu = nil
    private var target = nil

    private val lookup by lazy {
        SymbolLookup.libraryLookup(
            "/usr/lib/libSystem.B.dylib",
            Arena.global()
        )
    }

    private val mainQueue by lazy {
        lookup.find("_dispatch_main_q").orElseThrow()
    }

    private val dispatchSync by lazy {
        Ffm.downcall(
            lookup,
            "dispatch_sync_f",
            FunctionDescriptor.ofVoid(
                ADDRESS, ADDRESS, ADDRESS
            )
        )
    }

    private val isMainThread by lazy {
        Ffm.downcall(
            lookup,
            "pthread_main_np",
            FunctionDescriptor.of(JAVA_INT)
        )
    }

    private val installCallback by lazy {
        ObjC.upcall(
            MacTrayMenu::class.java,
            "installNative",
            FunctionDescriptor.ofVoid(ADDRESS)
        )
    }

    private val targetClass by lazy {
        val descriptor = FunctionDescriptor.ofVoid(
            ADDRESS, ADDRESS, ADDRESS
        )

        val owner = MacTrayMenu::class.java

        ObjC.defineClass(
            "XDMNativeStatusTarget",
            mapOf(
                "restoreWindow:" to (
                    ObjC.upcall(
                        owner, "restoreWindow", descriptor
                    ) to "v@:@"
                ),
                "exitApplication:" to (
                    ObjC.upcall(
                        owner, "exitApplication", descriptor
                    ) to "v@:@"
                )
            )
        )
    }

    fun install(image: BufferedImage): Boolean {
        if (installed) return true

        return runCatching {
            val png = ByteArrayOutputStream().use {
                check(ImageIO.write(image, "png", it))
                it.toByteArray()
            }

            pending = Installation(
                png,
                I8N.text("MSG_RESTORE"),
                I8N.text("MENU_EXIT")
            )

            if ((isMainThread.invoke() as Int) != 0) {
                installNative(nil)
            } else {
                dispatchSync.invoke(
                    mainQueue, nil, installCallback
                )
            }

            installed
        }.onFailure {
            Logger.error("Native status item failed", it)
        }.getOrDefault(false)
    }

    @JvmStatic
    fun installNative(context: MemorySegment) {
        try {
            val data = pending ?: return

            ObjC.autoreleasing {
                val bar = ObjC.call(
                    ObjC.cls("NSStatusBar"),
                    "systemStatusBar"
                )

                statusItem = ObjC.send(
                    FunctionDescriptor.of(
                        ADDRESS, ADDRESS, ADDRESS, JAVA_DOUBLE
                    )
                ).invoke(
                    bar,
                    ObjC.sel("statusItemWithLength:"),
                    -1.0
                ) as MemorySegment

                check(statusItem != nil)

                ObjC.call(statusItem, "retain")

                val button = ObjC.call(statusItem, "button")
                check(button != nil)

                target = ObjC.call(targetClass, "new")
                check(target != nil)

                menu = ObjC.call(ObjC.cls("NSMenu"), "new")
                check(menu != nil)

                setBool(menu, "setAutoenablesItems:", false)

                addItem(data.restoreLabel, "restoreWindow:")

                sendVoid(
                    menu,
                    "addItem:",
                    ObjC.call(
                        ObjC.cls("NSMenuItem"),
                        "separatorItem"
                    )
                )

                addItem(data.exitLabel, "exitApplication:")

                setImage(button, data.png)

                sendVoid(
                    button, "setToolTip:", ObjC.nsString("XDM")
                )

                sendVoid(statusItem, "setMenu:", menu)

                installed = true
                Logger.info("Native macOS status item installed")
            }
        } catch (ex: Throwable) {
            Logger.error("Could not install native status item", ex)

            runCatching {
                ObjC.autoreleasing {
                    if (statusItem != nil) {
                        val bar = ObjC.call(
                            ObjC.cls("NSStatusBar"),
                            "systemStatusBar"
                        )

                        sendVoid(bar, "removeStatusItem:", statusItem)
                        release(statusItem)
                    }

                    release(menu)
                    release(target)
                }
            }

            statusItem = nil
            menu = nil
            target = nil
            installed = false
        } finally {
            pending = null
        }
    }

    private fun setImage(
        button: MemorySegment,
        png: ByteArray
    ) {
        Arena.ofConfined().use { arena ->
            val bytes = arena.allocate(png.size.toLong())
            bytes.copyFrom(MemorySegment.ofArray(png))

            val data = ObjC.send(
                FunctionDescriptor.of(
                    ADDRESS, ADDRESS, ADDRESS,
                    ADDRESS, JAVA_LONG
                )
            ).invoke(
                ObjC.cls("NSData"),
                ObjC.sel("dataWithBytes:length:"),
                bytes, png.size.toLong()
            ) as MemorySegment

            val image = ObjC.call(
                ObjC.call(ObjC.cls("NSImage"), "alloc"),
                "initWithData:",
                data
            )

            check(image != nil)

            try {
                val size = arena.allocate(sizeLayout)
                size.set(JAVA_DOUBLE, 0, 22.0)
                size.set(JAVA_DOUBLE, 8, 22.0)

                ObjC.send(
                    FunctionDescriptor.ofVoid(
                        ADDRESS, ADDRESS, sizeLayout
                    )
                ).invoke(
                    image, ObjC.sel("setSize:"), size
                )

                setBool(image, "setTemplate:", true)
                sendVoid(button, "setImage:", image)
            } finally {
                release(image)
            }
        }
    }

    private fun addItem(title: String, action: String) {
        val item = ObjC.send(
            FunctionDescriptor.of(
                ADDRESS, ADDRESS, ADDRESS,
                ADDRESS, ADDRESS, ADDRESS
            )
        ).invoke(
            menu,
            ObjC.sel("addItemWithTitle:action:keyEquivalent:"),
            ObjC.nsString(title),
            ObjC.sel(action),
            ObjC.nsString("")
        ) as MemorySegment

        sendVoid(item, "setTarget:", target)
    }

    @JvmStatic
    fun restoreWindow(
        receiver: MemorySegment,
        selector: MemorySegment,
        sender: MemorySegment
    ) {
        runCatching {
            SwingUtilities.invokeLater {
                app.showAppWindow()
            }
        }.onFailure {
            Logger.error("Could not schedule window restoration", it)
        }
    }

    @JvmStatic
    fun exitApplication(
        receiver: MemorySegment,
        selector: MemorySegment,
        sender: MemorySegment
    ) {
        runCatching {
            SwingUtilities.invokeLater {
                AppExit.exit()
            }
        }.onFailure {
            Logger.error("Could not schedule application exit", it)
        }
    }

    private fun sendVoid(
        receiver: MemorySegment,
        selector: String,
        argument: MemorySegment
    ) {
        ObjC.send(
            FunctionDescriptor.ofVoid(
                ADDRESS, ADDRESS, ADDRESS
            )
        ).invoke(receiver, ObjC.sel(selector), argument)
    }

    private fun setBool(
        receiver: MemorySegment,
        selector: String,
        value: Boolean
    ) {
        ObjC.send(
            FunctionDescriptor.ofVoid(
                ADDRESS, ADDRESS, JAVA_BYTE
            )
        ).invoke(
            receiver,
            ObjC.sel(selector),
            if (value) 1.toByte() else 0.toByte()
        )
    }

    private fun release(receiver: MemorySegment) {
        if (receiver == nil) return

        ObjC.send(
            FunctionDescriptor.ofVoid(ADDRESS, ADDRESS)
        ).invoke(receiver, ObjC.sel("release"))
    }
}
