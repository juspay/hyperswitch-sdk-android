package io.hyperswitch.cardformdemo

import android.content.Intent
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity

class HomeActivity : AppCompatActivity(R.layout.activity_home) {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        padForSystemBars()
        addScreen(R.string.save_card, R.string.save_card_description, SaveCardActivity::class.java)
        addScreen(R.string.save_card_xml, R.string.save_card_xml_description, SaveCardXmlActivity::class.java)
        addScreen(R.string.saved_card_cvc, R.string.saved_card_cvc_description, SavedCardCvcActivity::class.java)
    }

    private fun addScreen(@StringRes title: Int, @StringRes description: Int, screen: Class<out CardScreenActivity>) {
        val screens: LinearLayout = findViewById(R.id.screens)
        val card = layoutInflater.inflate(R.layout.item_screen, screens, false)
        card.findViewById<TextView>(R.id.title).setText(title)
        card.findViewById<TextView>(R.id.description).setText(description)
        card.setOnClickListener { startActivity(Intent(this, screen)) }
        screens.addView(card)
    }
}
