package com.simplecityapps.shuttle.ui.screens.sources.servers

import androidx.compose.ui.test.junit4.createComposeRule
import com.simplecityapps.mediaprovider.server.DiscoveredServer
import com.simplecityapps.mediaprovider.server.PlexAddressError
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.server.CustomHeader
import com.simplecityapps.shuttle.server.ServerOrigin
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ServerSignInTest {
    @get:Rule
    val rule = createComposeRule()

    private val robot = ServerSignInRobot(rule)

    @Test
    fun `Jellyfin asks for an address, username and password`() {
        robot.setContent(serverSignInForm(MediaProviderType.Jellyfin))

        robot.assertTextDisplayed("Add Jellyfin server")
        robot.assertTextDisplayed("e.g. 192.168.1.20:8096")
        robot.assertTextDisplayed("Remember password")
        robot.assertFieldCount(3)
    }

    @Test
    fun `More options asks to show the custom headers`() {
        robot.setContent(serverSignInForm(MediaProviderType.Jellyfin))

        robot.clickText("More options")

        robot.showAdvanced shouldBe listOf(true)
    }

    @Test
    fun `the expanded options list the custom headers`() {
        val form = ServerSignInForm(headers = listOf(CustomHeader("CF-Access-Client-Id", "id")), showAdvanced = true)
        robot.setContent(ServerSignInUiState(MediaProviderType.Jellyfin, form = form))

        robot.assertTextDisplayed("Custom headers")
        robot.assertTextDisplayed("Add header")
        robot.assertFieldCount(5)
    }

    @Test
    fun `an untrusted certificate shows its fingerprint and can be trusted`() {
        val step = ServerSignInStep.UntrustedCertificate(ServerOrigin.of("192.168.1.10", 8920), "abcdef", SignInError.Other("Couldn't connect"))
        robot.setContent(ServerSignInUiState(MediaProviderType.Jellyfin, step = step))

        robot.assertTextDisplayed("AB:CD:EF")
        robot.assertTextCount("Sign in", 0)
        robot.clickText("Trust certificate")
        robot.clickText("Cancel")

        robot.trusted shouldBe 1
        robot.retried shouldBe 1
    }

    @Test
    fun `an unencrypted public address names the host and can be continued or cancelled`() {
        val step = ServerSignInStep.UnencryptedAddress(ServerOrigin.of("music.example.com", 8096))
        robot.setContent(ServerSignInUiState(MediaProviderType.Jellyfin, step = step))

        robot.assertTextDisplayed("Connection not encrypted")
        robot.assertTextDisplayed("music.example.com:8096 uses http, so your password and sign-in details travel over the internet unencrypted. Anyone along the way could read them.")
        robot.assertTextCount("Sign in", 0)
        robot.clickText("Continue anyway")
        robot.clickText("Cancel")

        robot.continuedUnencrypted shouldBe 1
        robot.retried shouldBe 1
    }

    @Test
    fun `Emby shows its own title`() {
        robot.setContent(serverSignInForm(MediaProviderType.Emby))

        robot.assertTextDisplayed("Add Emby server")
    }

    @Test
    fun `Plex asks for no address or password - it signs in with plex_tv`() {
        robot.setContent(serverSignInForm(MediaProviderType.Plex))

        robot.assertTextDisplayed("Add Plex server")
        robot.assertTextDisplayed("Sign in to your Plex account in the browser, then come back here. Shuttle Music connects to your Plex Media Server for you.")
        robot.assertFieldCount(0)
        robot.clickText("Sign in with Plex")

        robot.authenticated shouldBe 1
    }

    @Test
    fun `awaiting the Plex PIN shows the code - where to enter it - and reopens the browser`() {
        robot.setContent(serverSignInAwaitingPin())

        robot.assertTextDisplayed("H7KQ")
        robot.assertTextDisplayed("Approve the sign-in in your browser. On another device, go to plex.tv/link and enter this code:")
        robot.clickText("Open browser")
        robot.clickText("Cancel")

        robot.openedUrls shouldBe listOf("https://app.plex.tv/auth#?code=H7KQ")
        robot.pinCancelled shouldBe 1
    }

    @Test
    fun `the PIN wait says what it's waiting for and how long the code lasts`() {
        robot.setContent(serverSignInAwaitingPin())

        robot.assertDescribed("Waiting for approval on plex.tv")
        robot.assertDescribed("H 7 K Q")
        robot.assertTextDisplayed("The code expires in 30 minutes.")
        robot.assertTextDisplayed("Copy code")
    }

    @Test
    fun `the Quick Connect wait can copy the code`() {
        robot.setContent(serverSignInAwaitingCode("123456"))

        robot.assertDescribed("Waiting for approval")
        robot.assertTextDisplayed("Copy code")
        robot.assertTextNotDisplayed("Sign in")
    }

    @Test
    fun `an outside tap only dismisses when no sign-in is under way`() {
        ServerSignInStep.Form.dismissesOnOutsideTap shouldBe true
        ServerSignInStep.Failed(SignInError.PinExpired).dismissesOnOutsideTap shouldBe true
        ServerSignInStep.Authenticating.dismissesOnOutsideTap shouldBe false
        serverSignInAwaitingPin().step.dismissesOnOutsideTap shouldBe false
        serverSignInAwaitingCode("123456").step.dismissesOnOutsideTap shouldBe false
    }

    @Test
    fun `the account's servers are listed - a shared one says so - and tapping one chooses it`() {
        robot.setContent(serverSignInChoosingServer(ServerChoice("home", "Home", owned = true), ServerChoice("friend", "Sam's Server", owned = false)))

        robot.assertTextDisplayed("Choose a server")
        robot.assertTextCount("Shared with you", 1)
        robot.clickText("Sam's Server")

        robot.chosenServers shouldBe listOf("friend")
    }

    @Test
    fun `an unreachable server says what was tried and offers a typed address`() {
        robot.setContent(serverSignInServerUnreachable())

        robot.assertTextDisplayed("Couldn't reach Home")
        robot.assertTextDisplayed("Shuttle Music signed in to your Plex account, but couldn't connect to Home.")
        robot.assertTextDisplayed("Tried: your home network (192.168.1.20), the internet (198.51.100.4), Plex Relay.")
        robot.assertTextDisplayed("Port 32400 is added if you leave it out.")
        robot.assertTextNotDisplayed("Choose another server")
    }

    @Test
    fun `Connect - Try again and Choose another server are forwarded`() {
        robot.setContent(serverSignInServerUnreachable(canChooseAnother = true))

        robot.clickText("Connect")
        robot.clickText("Try again")
        robot.clickText("Choose another server")

        robot.connectedToAddress shouldBe 1
        robot.retriedConnect shouldBe 1
        robot.backToServers shouldBe 1
    }

    @Test
    fun `a rejected address shows its reason on the field`() {
        robot.setContent(serverSignInServerUnreachable(address = "192.168.1.9", addressError = PlexAddressError.NoAnswer))

        robot.assertTextDisplayed("No Plex server answered at 192.168.1.9. Check the address, and that this phone is on the same network.")
    }

    @Test
    fun `an account that doesn't accept the server names it`() {
        robot.setContent(serverSignInServerUnreachable(address = "192.168.1.9", addressError = PlexAddressError.NotAccepted))

        robot.assertTextDisplayed("Home didn't accept your Plex account. Ask the server's owner to share it with you.")
    }

    @Test
    fun `checking an address shows progress and withholds the actions`() {
        robot.setContent(serverSignInServerUnreachable(address = "192.168.1.9", checking = true))

        robot.assertTextDisplayed("Connecting to 192.168.1.9…")
        robot.assertTextNotDisplayed("Try again")
    }

    @Test
    fun `Subsonic says an API key can stand in for the username and password`() {
        robot.setContent(serverSignInForm(MediaProviderType.Subsonic))

        robot.assertTextDisplayed("Add Navidrome / Subsonic server")
        robot.assertTextDisplayed("e.g. 192.168.1.20:8096")
        robot.assertTextDisplayed("Leave empty to sign in with an API key as the password")
        robot.assertFieldCount(3)
    }

    @Test
    fun `the fields show what's filled in and report typing`() {
        robot.setContent(serverSignInForm(MediaProviderType.Emby, ServerSignInForm(address = "http://emby:8096", username = "sam")))

        robot.assertTextDisplayed("http://emby:8096")
        robot.assertTextDisplayed("sam")
        robot.typeInto("Password", "secret")

        // A controlled field reports each edit; the state here never changes, so only the first matters.
        robot.passwords.first() shouldBe "secret"
    }

    @Test
    fun `missing fields say they're required`() {
        robot.setContent(serverSignInForm(form = ServerSignInForm(missing = setOf(ServerSignInField.Address, ServerSignInField.Username))))

        robot.assertTextNotDisplayed("e.g. 192.168.1.20:8096")
        robot.assertTextCount("Required", 2)
    }

    @Test
    fun `a saved password can't be revealed until it's cleared`() {
        robot.setContent(serverSignInForm(form = ServerSignInForm(password = "secret", passwordRevealable = false)))
        robot.assertRevealPasswordShown(false)
    }

    @Test
    fun `a typed password can be revealed`() {
        robot.setContent(serverSignInForm())
        robot.assertRevealPasswordShown(true)
    }

    @Test
    fun `the remember password switch reports its change`() {
        robot.setContent(serverSignInForm())

        robot.toggleRememberPassword()

        robot.rememberPassword shouldBe listOf(false)
    }

    @Test
    fun `Sign in and Cancel are forwarded`() {
        robot.setContent(serverSignInForm())

        robot.clickText("Sign in")
        robot.clickText("Cancel")

        robot.authenticated shouldBe 1
        robot.dismissed shouldBe 1
    }

    @Test
    fun `a Free user sees the streaming disclosure before connecting`() {
        robot.setContent(serverSignInForm(showProDisclosure = true))

        robot.assertTextDisplayed("Streaming from Jellyfin, Emby, Plex and Navidrome is part of Shuttle Music Pro. Free for 14 days.")
    }

    @Test
    fun `a Trial or Pro user doesn't see the disclosure`() {
        robot.setContent(serverSignInForm(showProDisclosure = false))

        robot.assertTextNotDisplayed("Streaming from Jellyfin, Emby, Plex and Navidrome is part of Shuttle Music Pro. Free for 14 days.")
    }

    @Test
    fun `while authenticating the form gives way to progress`() {
        robot.setContent(serverSignInAuthenticating())

        robot.assertTextDisplayed("Connecting to jellyfin.local:8096…")
        robot.assertFieldCount(0)
        robot.assertAuthenticateEnabled(false)
        robot.assertTextDisplayed("Cancel")
    }

    @Test
    fun `a successful sign-in says so`() {
        robot.setContent(serverSignInConnected())

        robot.assertTextDisplayed("Authentication successful")
        robot.assertAuthenticateEnabled(false)
    }

    @Test
    fun `a failed sign-in shows why above the form - and Sign in tries again`() {
        robot.setContent(serverSignInFailed("An error occurred. (401)"))

        robot.assertTextDisplayed("An error occurred. (401)")
        robot.assertFieldCount(3)
        robot.clickText("Sign in")

        robot.retried shouldBe 1
        robot.authenticated shouldBe 1
    }

    @Test
    fun `an address that is another kind of server offers to add it as that`() {
        robot.setContent(serverSignInOtherType(MediaProviderType.Emby))

        robot.assertTextDisplayed("This server looks like Emby. Add it as Emby?")
        robot.assertFieldCount(3)
        robot.clickText("Add as Emby")

        robot.switchedTo shouldBe listOf(MediaProviderType.Emby)
    }

    @Test
    fun `a failed Plex sign-in offers a retry in place of Sign in with Plex`() {
        robot.setContent(serverSignInFailed("Couldn't reach plex.tv", MediaProviderType.Plex))

        robot.assertTextNotDisplayed("Sign in with Plex")
        robot.clickText("Retry")

        robot.retried shouldBe 1
        robot.authenticated shouldBe 0
    }

    @Test
    fun `waiting on the PIN or choosing a server has no Sign in with Plex button`() {
        robot.setContent(serverSignInAwaitingPin())

        robot.assertTextNotDisplayed("Sign in with Plex")
    }

    @Test
    fun `Quick Connect isn't offered until the server reports it enabled`() {
        robot.setContent(serverSignInForm())
        robot.assertTextNotDisplayed("Use Quick Connect")
        robot.assertTextNotDisplayed("Quick Connect appears once Shuttle reaches your server")
        robot.assertTextNotDisplayed("Quick Connect is turned off on this server")
    }

    @Test
    fun `Quick Connect is offered once the server reports it enabled`() {
        robot.setContent(serverSignInForm(quickConnect = QuickConnectAvailability.Available))
        robot.assertTextDisplayed("Use Quick Connect")
    }

    @Test
    fun `a server that hasn't answered says when Quick Connect appears`() {
        robot.setContent(serverSignInForm(quickConnect = QuickConnectAvailability.NoAnswer))
        robot.assertTextDisplayed("Quick Connect appears once Shuttle reaches your server")
        robot.assertTextNotDisplayed("Use Quick Connect")
    }

    @Test
    fun `a server with Quick Connect switched off says so`() {
        robot.setContent(serverSignInForm(quickConnect = QuickConnectAvailability.TurnedOff))
        robot.assertTextDisplayed("Quick Connect is turned off on this server")
        robot.assertTextNotDisplayed("Use Quick Connect")
    }

    @Test
    fun `starting Quick Connect is forwarded`() {
        robot.setContent(serverSignInForm(quickConnect = QuickConnectAvailability.Available))

        robot.clickText("Use Quick Connect")

        robot.quickConnectStarted shouldBe 1
    }

    @Test
    fun `awaiting approval shows the code and a cancel action`() {
        robot.setContent(serverSignInAwaitingCode("123456"))

        robot.assertTextDisplayed("123456")
        robot.assertFieldCount(0)
        robot.clickText("Cancel")

        robot.quickConnectCancelled shouldBe 1
    }

    @Test
    fun `servers on the local network are offered - and tapping one fills in its address`() {
        robot.setContent(serverSignInForm(discoveredServers = listOf(DiscoveredServer("Living Room", "http://192.168.1.10:8096"))))

        robot.assertTextDisplayed("On your network")
        robot.clickText("Living Room")

        robot.addresses shouldBe listOf("http://192.168.1.10:8096")
    }

    @Test
    fun `with nothing found on the network no suggestions show`() {
        robot.setContent(serverSignInForm())
        robot.assertTextNotDisplayed("On your network")
    }
}
