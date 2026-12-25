---
name: paperbutterfly-docs
description: Consult this built-in guide first for help with PaperButterfly (纸蝴蝶), including “this app”, its features, setup, controls and troubleshooting. Use the relevant action tools for requests to search or create media. Skip unrelated conversation.
---

Answer in the user's language. Give the shortest path for their platform using the actual menu labels. Distinguish supported features from known settings in this turn. Explain how to check unknown settings. Never claim to have inspected or changed the device. Ask only for redacted errors, never keys or an exported configuration.

## overview
PaperButterfly is a mobile chat app that connects directly to services you choose. Regular chats can research the web, interpret images, generate images or videos and show interactive cards, depending on your models and services. Characters have separate profiles and chat histories. History stays on the device. Remote services receive the conversation context, attachments or tool results needed for the request.

## setup
Open Settings → Add Provider. Pick a preset or supply a custom Base URL. Match the service's protocol (OpenAI Chat Completions or Anthropic Messages) and enter its API key. Tap Test Connection and Fetch Models, select a chat model and save. Enter a model ID manually if the service has no model list. For failures check the protocol, endpoint, key permissions and phone connectivity. A local server must be reachable from the phone. On the phone, localhost refers to the phone itself.

## web_search
Ask for web research in a regular chat or share a public link to read. Supported direct DeepSeek Flash connections offer native web search. You can also add a Bocha API key in Settings → Web Research for web and image searches. Tap the page count to see queries, candidates and errors. It counts distinct pages in that group, including candidates the model may not have read. Tap a cited source or ask a follow-up about it.

## image_search
To find existing pictures online in a regular chat, enter your key in Settings → Web Research and tap Save Bocha API Key. Native DeepSeek web search and image generation do not supply Bocha image search. Direct image links and built-in verified portrait links can load separately. For image errors, expand the image search count or failure row. The page count refers only to web pages. Allow network access for this turn and ask for photos of a specific subject. Even when candidates exist, the host can block embedding, URLs can expire or a download can fail. Try another source or upload a local photo. Analyzing the picture also requires vision support.

## vision
Check image support under Settings → Manage Models. If the main model accepts images, attach a picture and ask about it. For a text-only model, select an image-capable Vision Model in the regular chat's model settings. Characters can use their own vision model. Verify provider support before marking a model as image-capable.

## creation
Open Settings → Creative Models and choose Set Up Image Generation or Set Up Video Generation. Set the corresponding endpoint, model and credentials separately. Describe the desired output in a regular chat or specify an existing image to animate. Providers may charge for generation. If a video was already submitted, check its status before submitting again.

## cards
Turn on Settings → Experimental Features → Generative UI. In a regular chat try “Compare Store A at $44 and Store B at $23 in a bar chart.” The model can return charts, tables or forms and may still answer in text. Submitting a form sends the entered values back into the chat. Character chats use Markdown and do not render generative cards.

## characters
In a regular chat, ask a tool-capable model to create a character. Choose Review & Edit to change the name, profile, greeting, scene, behavior guidelines and story outline. You can select a model and optionally pick an avatar and chat background from your photo library. Tap Create Character to save. Create Now saves the original draft with both photos empty. Manage saved profiles under Characters. To create one manually, open Characters → New Character. Set the profile, opening line and chat model. Optionally select a vision model, avatar and background. Use Edit Character to update the opening line in existing chats. Long-press a regular character reply to edit it. Character chats skip regular chat tools including web research, media generation and this guide.

## history
Scroll to the top of Chats or Characters to search. Each tab searches separately. Regular chats match titles, messages and visible card text. For multiple matches, tap the conversation then the result to jump to it. Character opening lines are excluded. Warn before rewinding. Long-press your message and confirm rewind to remove it and all later messages and restore your input as a draft. Rewinding to a completed assistant reply keeps that reply and removes later messages.

## transfer
On the old device choose Settings → … → Export Configuration to Clipboard. Transfer the contents securely. On the new device choose Settings → … → Import Configuration from Clipboard and review before confirming. iOS and Android share provider and model settings and optional Bocha, image and video service settings. Exports can contain plain-text API keys. Never paste them into a chat. History, attachments, characters and their model bindings stay on the original device.

## language
Choose Simplified Chinese or English under Settings → Language. The interface and built-in prompts for future requests follow that choice. Existing messages, titles, character profiles and user-entered text stay in the original language. Ask in chat for a specific response language.

## updates
On Android use Settings → App Version → Check for Updates to check published GitHub and GitCode releases. Confirm installation in the system dialog after download. For iOS build from source. The Android APK and its updater do not apply to iPhones. This bundled guide cannot verify the latest remote version.
