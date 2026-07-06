# Overview

BlueTube is a FOSS Youtube web application designed to be an alternative Youtube app for those running custom ROMs without google play services. The app is designed to deliver a user experience similar to the official YouTube app with a few QOL improvements.

# Key Features

User Interface:

* Layout similar to the YouTube mobile app.
* Custom blue app icon + theme to create a more “on-brand” feel.

Picture-in-Picture Mode:

* Allows users to watch videos in a resizable floating window while on the device's home screen or while multitasking.

Background Play:

* Users can continue listening to video audio even when the device’s screen is off.

Compatibility:

* As a web app, there are no minimum requirements for downloading and running the application.
* No Google Play Services needed to use the app.

User Accounts:

* Users can log in with their Google accounts for a personalized feed and subscriptions.

# Development and Technology

BlueTube is built as a specialized YouTube web wrapper for Android, using Java for the application logic and XML for layouts, drawables, themes, splash screen resources, and AndroidManifest configuration. The app uses a customized WebView implementation to render the YouTube mobile web interface while adding native Android features such as background playback, Picture-in-Picture mode, media sessions, and system media integration. BlueTube also uses AndroidX libraries, Material Design components, Facebook Shimmer for loading effects, and Gradle with the Groovy DSL for build automation and dependency management. The project targets Android 15, API 35, and is designed as a lightweight FOSS YouTube web application for users who want a YouTube-like experience without relying on Google Play Services. 

