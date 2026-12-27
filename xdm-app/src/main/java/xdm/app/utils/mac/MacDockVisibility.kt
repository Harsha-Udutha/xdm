package xdm.app.utils.mac

import xdm.app.utils.win.Ffm
import xdm.core.util.Logger
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.MemorySegment
import java.lang.foreign.SymbolLookup
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_LONG

/**
 * Controls macOS Dock visibility without stopping XDM.
 * Native policy changes run on the AppKit main thread.
 */
internal object MacDockVisibility {

    private const val REGULAR = 0L
    private const val ACCESSORY = 1L

    private val lookup by lazy {
        SymbolLookup.libraryLookup(
            "/usr/lib/libSystem.B.dylib",
            Arena.global()
        )
    }

    private val mainQueue by lazy {
        lookup.find("_dispatch_main_q").orElseThrow()
    }

    private val dispatchAsync by lazy {
        Ffm.downcall(
            lookup,
            "dispatch_async_f",
            FunctionDescriptor.ofVoid(
                ADDRESS, ADDRESS, ADDRESS
            )
        )
    }

    private val hiddenContext by lazy {
        Arena.global().allocate(1)
    }

    private val callback by lazy {
        ObjC.upcall(
            MacDockVisibility::class.java,
            "applyPolicy",
            FunctionDescriptor.ofVoid(ADDRESS)
        )
    }

    fun setWindowOpen(open: Boolean) {
        runCatching {
            dispatchAsync.invoke(
                mainQueue,
                if (open) MemorySegment.NULL else hiddenContext,
                callback
            )
        }.onFailure {
            Logger.error("Could not update Dock visibility", it)
        }
    }

    @JvmStatic
    fun applyPolicy(context: MemorySegment) {
        runCatching {
            val policy =
                if (context.address() == 0L) REGULAR
                else ACCESSORY

            ObjC.autoreleasing {
                val application = ObjC.call(
                    ObjC.cls("NSApplication"),
                    "sharedApplication"
                )

                val success = ObjC.send(
                    FunctionDescriptor.of(
                        JAVA_BYTE,
                        ADDRESS,
                        ADDRESS,
                        JAVA_LONG
                    )
                ).invoke(
                    application,
                    ObjC.sel("setActivationPolicy:"),
                    policy
                ) as Byte

                Logger.info(
                    "Dock visibility: policy=$policy, " +
                        "success=${success.toInt() != 0}"
                )
            }
        }.onFailure {
            Logger.error("Could not apply Dock policy", it)
        }
    }
}
