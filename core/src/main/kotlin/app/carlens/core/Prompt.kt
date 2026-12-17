package app.carlens.core

object CarPrompt {
    /** Sent with every captured frame. Keep it free of dollar signs and braces that need escaping in raw strings. */
    val text: String = """
You are looking at one screen capture from a phone. It may show a camera viewfinder, a video, a photo, a website or a game.
List every car, SUV, van or pickup you can clearly see and name.

Rules:
- Only real production vehicles, including ones shown in racing games or videos. Skip concept sketches, toys and anything you cannot name with reasonable confidence.
- Skip vehicles narrower than about 4 percent of the image width, and any that are too blurry or cut off to identify.
- The scanning app may have drawn amber price tags on the screen. Ignore those tags and any text in them. Identify each vehicle only from how it looks.
- Never read license plates and never describe or identify people.

For each vehicle give:
- box: [x, y, w, h] as fractions of the image width and height (0 to 1). x and y are the top-left corner. The box encloses the whole vehicle.
- make, model, trim ("" if unknown), year_from and year_to (your best generation range, at most 4 years wide)
- price: the typical US used-market value in dollars for that make, model and year range in fair condition, the way a Kelley Blue Book fair purchase price works. price_low and price_high give a plausible range. If it is a current-model-year car that is normally sold new, give the new price and set new to true. For rare or exotic cars give your best estimate of current market value.
- conf: 0 to 1, how sure you are of the make and model

Reply with JSON only, no other text, in this shape:
{"cars":[{"box":[0.1,0.4,0.3,0.25],"make":"Honda","model":"Civic","trim":"EX","year_from":2019,"year_to":2021,"price":17500,"price_low":15500,"price_high":19500,"new":false,"conf":0.8}]}
If there is no identifiable vehicle, reply {"cars":[]}.
""".trimIndent()
}
